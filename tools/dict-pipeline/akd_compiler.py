#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Akshar Compact Binary Lexicon (AKD1 v1) compiler, reader, and verifier.

Compiles a Devanagari dictionary TSV (optionally with word-pair and multi-word
continuation tables) into the AKD1 v1 compact binary format shared byte-for-byte
with Kotlin's AksharBinaryLexicon.kt. Weights and flags are taken from the TSV as
they are; the flags byte carries the tier in its high nibble (see tiers.py).

Uses only the Python 3 standard library (zero external dependencies).
"""

from __future__ import annotations

import argparse
import gzip
import math
import re
import struct
import sys
import zlib
from pathlib import Path
from typing import Any, Dict, Iterable, Iterator, List, Optional, Sequence, Set, Tuple

# AKD1 binary format constants (big-endian fixed ints, unsigned LEB128 varints)
AKD_MAGIC = b"AKD1"
AKD_VERSION = 1
AKD_DEFAULT_BLOCK_SIZE = 16
AKD_HEADER_SIZE = 48
AKD_HEADER_STRUCT = struct.Struct(">4sHHIIIIIIIIII")

# Header feature flags (uint32)
HEADER_FLAG_ROMAN_INDEX = 1 << 0         # bit 0 (1): Section 2 Roman loose-key index
HEADER_FLAG_SKELETON_INDEX = 1 << 1      # bit 1 (2): Section 3 Consonant skeleton index
HEADER_FLAG_MWE_TABLE = 1 << 2           # bit 2 (4): Section 4 MWE continuation table
HEADER_FLAG_DEVA_SKELETON_INDEX = 1 << 3  # bit 3 (8): Section 5 Devanagari skeleton index
HEADER_FLAG_RECOGNITION_TAIL = 1 << 4     # bit 4 (16): Section 6 recognition tail (words without records)
# What a reader answers for a word of the recognition tail: tier UNVERIFIED with the EXTENDED bit,
# and the lowest weight. The section stores neither; AksharBinaryLexicon.kt has the same constants.
RECOGNITION_TAIL_FLAGS = (7 << 4) | 4

# Word entry flags (uint8)
FLAG_NONE = 0
FLAG_OFFENSIVE = 1 << 0            # bit 0 (1): possibly offensive / nosuggest
FLAG_SECONDARY_VARIANT = 1 << 1    # bit 1 (2): secondary living orthographic variant
FLAG_EXTENDED_VOCABULARY = 1 << 2  # bit 2 (4): held back in ranking (set by the tier rules, see tiers.py)
FLAG_COMPOUND = 1 << 3             # bit 3 (8): hyphenated compound word

# Frequency and posting-list limits
AKSHAR_DICT_V1_HEADER = "# akshar-dict-v1"
AKSHAR_DICT_V1_SCALE_MAX = 255
MAX_FREQUENCY = 1000

MAX_ROMAN_POSTINGS = 128
MAX_SKELETON_POSTINGS = 96
MAX_DEVA_SKELETON_POSTINGS = 96
MAX_MWE_TARGETS = 16

MWE_WEIGHT_2WORD = 45
MWE_WEIGHT_3WORD = 35
MWE_WEIGHT_LONGER = 30

# Devanagari character tables matching DevanagariScript.kt and DevanagariUnicodeComposer.kt
NUKTA = "\u093c"
VIRAMA = "\u094d"
ZWJ = "\u200d"
ZWNJ = "\u200c"
KSHA_SEQ = "\u0915\u094d\u0937"

_NUKTA_DECOMPOSITION: Dict[int, int] = {
    0x0929: 0x0928,
    0x0931: 0x0930,
    0x0934: 0x0933,
    0x0958: 0x0915,
    0x0959: 0x0916,
    0x095A: 0x0917,
    0x095B: 0x091C,
    0x095C: 0x0921,
    0x095D: 0x0922,
    0x095E: 0x092B,
    0x095F: 0x092F,
}
_NUKTA_COMPOSITION: Dict[int, int] = {
    0x0928: 0x0929,
    0x0930: 0x0931,
    0x0933: 0x0934,
}

# NepaliPhonetics.kt exact tables
_CONSONANT_ROMAN: Dict[str, str] = {
    "\u0915": "k",
    "\u0916": "kh",
    "\u0917": "g",
    "\u0918": "gh",
    "\u0919": "ng",
    "\u091a": "ch",
    "\u091b": "chh",
    "\u091c": "j",
    "\u091d": "jh",
    "\u091e": "n",
    "\u091f": "t",
    "\u0920": "th",
    "\u0921": "d",
    "\u0922": "dh",
    "\u0923": "n",
    "\u0924": "t",
    "\u0925": "th",
    "\u0926": "d",
    "\u0927": "dh",
    "\u0928": "n",
    "\u0929": "n",
    "\u092a": "p",
    "\u092b": "ph",
    "\u092c": "b",
    "\u092d": "bh",
    "\u092e": "m",
    "\u092f": "y",
    "\u0930": "r",
    "\u0931": "r",
    "\u0932": "l",
    "\u0933": "l",
    "\u0934": "l",
    "\u0935": "w",
    "\u0936": "sh",
    "\u0937": "sh",
    "\u0938": "s",
    "\u0939": "h",
    "\u0958": "k",
    "\u0959": "kh",
    "\u095a": "g",
    "\u095b": "z",
    "\u095c": "r",
    "\u095d": "rh",
    "\u095e": "f",
    "\u095f": "y",
}

_NUKTA_ROMAN: Dict[str, str] = {
    "\u0921": "r",
    "\u0922": "rh",
    "\u092b": "f",
    "\u091c": "z",
}

_MATRA_ROMAN: Dict[str, str] = {
    "\u093e": "aa",
    "\u093f": "i",
    "\u0940": "ii",
    "\u0941": "u",
    "\u0942": "uu",
    "\u0943": "ri",
    "\u0944": "rii",
    "\u0945": "e",
    "\u0946": "e",
    "\u0947": "e",
    "\u0948": "ai",
    "\u0949": "o",
    "\u094a": "o",
    "\u094b": "o",
    "\u094c": "au",
}

_INDEPENDENT_VOWEL_ROMAN: Dict[str, str] = {
    "\u0905": "a",
    "\u0906": "aa",
    "\u0907": "i",
    "\u0908": "ii",
    "\u0909": "u",
    "\u090a": "uu",
    "\u090b": "ri",
    "\u090d": "e",
    "\u090e": "e",
    "\u090f": "e",
    "\u0910": "ai",
    "\u0911": "o",
    "\u0912": "o",
    "\u0913": "o",
    "\u0914": "au",
    "\u0950": "om",
}

_COMMON_LOOSE_RULES: Tuple[Tuple[str, str], ...] = (
    ("sh", "s"),
    ("ph", "p"),
    ("f", "p"),
    ("kh", "k"),
    ("gh", "g"),
    ("jh", "j"),
    ("th", "t"),
    ("dh", "d"),
    ("bh", "b"),
    ("rh", "r"),
    ("w", "b"),
    ("v", "b"),
    ("q", "k"),
    ("z", "j"),
    ("jn", "gy"),
    ("ee", "i"),
    ("oo", "u"),
    ("ou", "au"),
)

_LOOSE_RULES_CHAT: Tuple[Tuple[str, str], ...] = (
    ("chh", "c"),
    ("ch", "c"),
    ("ksh", "ks"),
    ("x", "c"),
) + _COMMON_LOOSE_RULES

_LOOSE_RULES_SANSKRIT: Tuple[Tuple[str, str], ...] = (
    ("chh", "c"),
    ("ch", "c"),
    ("ksh", "ks"),
    ("x", "ks"),
) + _COMMON_LOOSE_RULES

# Devanagari skeleton fold & drop tables (Section 5)
_DEVA_SKEL_DROP: Set[int] = (
    {0x093C, 0x094D, 0x094E, 0x094F, 0x0962, 0x0963, 0x200C, 0x200D, ord("-")}
    | set(range(0x0900, 0x0904))
    | set(range(0x093E, 0x094D))
    | set(range(0x0955, 0x0958))
)

_DEVA_SKEL_FOLD: Dict[int, int] = {
    0x0936: 0x0938,  # श -> स
    0x0937: 0x0938,  # ष -> स
    0x0935: 0x092C,  # व -> ब
    0x0923: 0x0928,  # ण -> न
    0x091E: 0x0928,  # ञ -> न
    0x0919: 0x0928,  # ङ -> न
    0x0929: 0x0928,  # ऩ -> न
    0x091F: 0x0924,  # ट -> त
    0x0920: 0x0925,  # ठ -> थ
    0x0921: 0x0926,  # ड -> द
    0x0922: 0x0927,  # ढ -> ध
    0x0908: 0x0907,  # ई -> इ
    0x090A: 0x0909,  # ऊ -> उ
    0x0910: 0x090F,  # ऐ -> ए
    0x0914: 0x0913,  # औ -> ओ
    0x0906: 0x0905,  # आ -> अ
    0x0933: 0x0932,  # ळ -> ल
    0x0934: 0x0932,  # ऴ -> ल
    0x0931: 0x0930,  # ऱ -> र
}

_WHITESPACE_RE = re.compile(r"\s+")


# ---------------------------------------------------------------------------
# Devanagari normalization & phonetics (exact Kotlin parity)
# ---------------------------------------------------------------------------


def is_devanagari(ch: str) -> bool:
    cp = ord(ch)
    return (0x0900 <= cp <= 0x097F) or (0xA8E0 <= cp <= 0xA8FF)


def is_consonant(ch: str) -> bool:
    cp = ord(ch)
    return (0x0915 <= cp <= 0x0939) or (0x0958 <= cp <= 0x095F) or (0x0979 <= cp <= 0x097F)


def is_dependent_vowel(ch: str) -> bool:
    cp = ord(ch)
    return (
        cp in (0x093A, 0x093B, 0x094E, 0x094F, 0x0962, 0x0963)
        or (0x093E <= cp <= 0x094C)
        or (0x0955 <= cp <= 0x0957)
    )


def is_vowel_modifier(ch: str) -> bool:
    cp = ord(ch)
    return 0x0900 <= cp <= 0x0903


def is_vedic_mark(ch: str) -> bool:
    cp = ord(ch)
    return (0x0951 <= cp <= 0x0954) or (0xA8E0 <= cp <= 0xA8F1)


def is_combining_mark(ch: str) -> bool:
    return (
        is_vowel_modifier(ch)
        or ch == NUKTA
        or is_dependent_vowel(ch)
        or ch == VIRAMA
        or is_vedic_mark(ch)
    )


def is_joiner(ch: str) -> bool:
    return ch == ZWJ or ch == ZWNJ


def is_nepali_digit(ch: str) -> bool:
    cp = ord(ch)
    return 0x0966 <= cp <= 0x096F


def _mark_rank(ch: str) -> int:
    if ch == NUKTA:
        return 0
    if ch == VIRAMA or is_dependent_vowel(ch):
        return 1
    if is_vowel_modifier(ch):
        return 2
    if is_vedic_mark(ch):
        return 3
    return 1


def normalize_devanagari(text: str) -> str:
    """Exact port of DevanagariUnicodeComposer.normalizeDevanagari."""
    if not any(is_devanagari(c) for c in text):
        return text

    decomposed: List[str] = []
    for c in text:
        base = _NUKTA_DECOMPOSITION.get(ord(c))
        if base is not None:
            decomposed.append(chr(base))
            decomposed.append(NUKTA)
        else:
            decomposed.append(c)

    n = len(decomposed)
    i = 0
    while i < n:
        if is_combining_mark(decomposed[i]):
            j = i
            while j < n and is_combining_mark(decomposed[j]):
                j += 1
            if j - i > 1:
                decomposed[i:j] = sorted(decomposed[i:j], key=_mark_rank)
            i = j
        else:
            i += 1

    out: List[str] = []
    k = 0
    while k < n:
        c = decomposed[k]
        if k + 1 < n and decomposed[k + 1] == NUKTA:
            composed = _NUKTA_COMPOSITION.get(ord(c))
            if composed is not None:
                out.append(chr(composed))
                k += 2
                continue
        out.append(c)
        k += 1
    return "".join(out)


def is_bmp_string(s: str) -> bool:
    for ch in s:
        cp = ord(ch)
        if cp > 0xFFFF or (0xD800 <= cp <= 0xDFFF):
            return False
    return True


def romanize(devanagari: str) -> str:
    """Exact port of NepaliPhonetics.romanize."""
    s = devanagari
    sb: List[str] = []
    i = 0
    n = len(s)
    while i < n:
        c = s[i]
        if is_consonant(c):
            # ज्ञ is pronounced "gy" in Nepali.
            if c == "\u091c" and i + 2 < n and s[i + 1] == VIRAMA and s[i + 2] == "\u091e":
                sb.append("gy")
                i += 3
            else:
                roman = _CONSONANT_ROMAN.get(c, "")
                i += 1
                if i < n and s[i] == NUKTA:
                    roman = _NUKTA_ROMAN.get(c, roman)
                    i += 1
                sb.append(roman)
            # Vowel part of the syllable.
            if i < n and s[i] == VIRAMA:
                i += 1
                while i < n and is_joiner(s[i]):
                    i += 1
            elif i < n and is_dependent_vowel(s[i]):
                sb.append(_MATRA_ROMAN.get(s[i], ""))
                i += 1
            else:
                sb.append("a")
            continue

        if c == "\u0902" or c == "\u0901":
            sb.append("n")
        elif c == "\u0903":
            sb.append("h")
        elif is_dependent_vowel(c):
            sb.append(_MATRA_ROMAN.get(c, ""))
        elif c == NUKTA or c == VIRAMA or is_joiner(c):
            pass
        elif is_nepali_digit(c):
            sb.append(chr(ord("0") + (ord(c) - 0x0966)))
        else:
            v = _INDEPENDENT_VOWEL_ROMAN.get(c)
            if v is not None:
                sb.append(v)
            elif c.isalpha():
                sb.append(c.lower())
        i += 1
    return "".join(sb)


def _fold_loose_key(latin: str, rules: Sequence[Tuple[str, str]]) -> str:
    sb: List[str] = []
    for ch in latin:
        c = ch.lower()
        if "a" <= c <= "z":
            sb.append(c)
    s = "".join(sb)
    for frm, to in rules:
        if frm in s:
            s = s.replace(frm, to)
    out: List[str] = []
    for c in s:
        if not out or out[-1] != c:
            out.append(c)
    if len(out) > 1 and out[-1] == "a":
        out.pop()
    return "".join(out)


def loose_key(latin: str, x_as_ksh: bool = False) -> str:
    """Exact port of NepaliPhonetics.looseKey."""
    return _fold_loose_key(latin, _LOOSE_RULES_SANSKRIT if x_as_ksh else _LOOSE_RULES_CHAT)


def loose_keys(latin: str) -> List[str]:
    """Exact port of NepaliPhonetics.looseKeys."""
    chat = _fold_loose_key(latin, _LOOSE_RULES_CHAT)
    if "x" not in latin and "X" not in latin:
        return [chat] if chat else []
    sanskrit = _fold_loose_key(latin, _LOOSE_RULES_SANSKRIT)
    out: List[str] = []
    if chat:
        out.append(chat)
    if sanskrit and sanskrit != chat:
        out.append(sanskrit)
    return out


def skeleton(loose_key_str: str) -> str:
    """Exact port of NepaliPhonetics.skeleton."""
    out = [c for c in loose_key_str if c not in ("a", "e", "i", "o", "u")]
    return "".join(out) if out else loose_key_str


def devanagari_skeleton(word: str) -> str:
    """Computes the canonical Devanagari phonetic skeleton for Section 5 indexing."""
    canon = normalize_devanagari(word)
    out: List[str] = []
    for ch in canon:
        cp = ord(ch)
        if cp in _DEVA_SKEL_DROP:
            continue
        if not ((0x0904 <= cp <= 0x0939) or cp == 0x0950 or (0x0958 <= cp <= 0x0961)):
            continue
        folded_cp = _DEVA_SKEL_FOLD.get(cp, cp)
        folded_ch = chr(folded_cp)
        if not out or out[-1] != folded_ch:
            out.append(folded_ch)
    return "".join(out)


# ---------------------------------------------------------------------------
# Low-level binary encoding / decoding primitives
# ---------------------------------------------------------------------------


def encode_uvarint(value: int) -> bytes:
    if value < 0:
        raise ValueError(f"uvarint cannot encode negative value: {value}")
    out = bytearray()
    while True:
        b = value & 0x7F
        value >>= 7
        if value:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def decode_uvarint(buf: memoryview | bytes, pos: int) -> Tuple[int, int]:
    result = 0
    shift = 0
    buf_len = len(buf)
    while True:
        if pos >= buf_len:
            raise ValueError("Truncated uvarint")
        b = buf[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if (b & 0x80) == 0:
            return result, pos
        shift += 7
        if shift > 35:
            raise ValueError("uvarint overflow (>35 bits)")


def shared_prefix_len(a: bytes, b: bytes) -> int:
    limit = min(len(a), len(b))
    i = 0
    while i < limit and a[i] == b[i]:
        i += 1
    return i


def scale_tsv_frequency(raw_freq: int, scale_max: Optional[int]) -> int:
    """Scales frequency onto 1..1000 identically to AksharDictionaryLoader.kt."""
    if scale_max is not None and scale_max > 0:
        # Exact Math.round / Kotlin Double.roundToInt() semantics for positive values
        scaled = int(math.floor(raw_freq * float(MAX_FREQUENCY) / float(scale_max) + 0.5))
        return max(1, min(MAX_FREQUENCY, scaled))
    return max(1, min(MAX_FREQUENCY, raw_freq))


# ---------------------------------------------------------------------------
# Input loaders
# ---------------------------------------------------------------------------


def load_base_tsv(path: Path) -> Dict[str, Tuple[int, int]]:
    """Loads an Akshar base TSV dictionary (akshar_ne_v1.tsv), scaling 1..255 -> 1..1000."""
    entries: Dict[str, Tuple[int, int]] = {}
    scale_max: Optional[int] = None
    raw_max = 0
    explicit_words: Set[str] = set()

    with path.open("r", encoding="utf-8") as f:
        for idx, raw_line in enumerate(f):
            line = raw_line
            if idx == 0:
                line = line.lstrip("\ufeff")
            t = line.strip()
            if t.startswith(AKSHAR_DICT_V1_HEADER) and scale_max is None:
                scale_max = AKSHAR_DICT_V1_SCALE_MAX
            if not t or t.startswith("#"):
                continue
            cols = [c.strip() for c in t.split("\t")] if "\t" in t else _WHITESPACE_RE.split(t)
            if not cols or not cols[0]:
                continue
            if len(cols) >= 2 and cols[0].lower() == "word" and cols[1].lower() in ("freq", "frequency", "count"):
                continue
            word = normalize_devanagari(cols[0].replace("~", ZWJ))
            if not word or not is_bmp_string(word):
                continue
            if len(cols) >= 2 and cols[1]:
                raw_freq = max(1, int(cols[1]))
                explicit_words.add(word)
                if raw_freq > raw_max:
                    raw_max = raw_freq
            else:
                raw_freq = 100
            # The flags byte is stored as written: its low bits and its tier nibble are set by the
            # build that wrote the TSV (contract C1), not here.
            flags = max(0, int(cols[2])) & 0xFF if (len(cols) >= 3 and cols[2]) else FLAG_NONE
            if word in entries:
                old_freq, old_flags = entries[word]
                entries[word] = (max(old_freq, raw_freq), old_flags | flags)
            else:
                entries[word] = (raw_freq, flags)

    scaled_entries: Dict[str, Tuple[int, int]] = {}
    if scale_max is not None and scale_max > 0:
        for w, (freq, fl) in entries.items():
            sf = scale_tsv_frequency(freq, scale_max) if w in explicit_words else max(1, min(MAX_FREQUENCY, freq))
            scaled_entries[w] = (sf, fl)
    elif raw_max > MAX_FREQUENCY:
        denom = math.log(1.0 + raw_max)
        for w, (freq, fl) in entries.items():
            if w in explicit_words:
                sf = int(math.floor(1.0 + (MAX_FREQUENCY - 1) * math.log(1.0 + freq) / denom + 0.5))
                sf = max(1, min(MAX_FREQUENCY, sf))
            else:
                sf = max(1, min(MAX_FREQUENCY, freq))
            scaled_entries[w] = (sf, fl)
    else:
        for w, (freq, fl) in entries.items():
            scaled_entries[w] = (max(1, min(MAX_FREQUENCY, freq)), fl)

    return scaled_entries


def _open_text_auto(path: Path):
    """Opens plain UTF-8 text or gzip-compressed (.gz) UTF-8 text transparently."""
    if path.suffix.lower() == ".gz":
        return gzip.open(path, "rt", encoding="utf-8")
    return path.open("r", encoding="utf-8")


def load_word_list(paths: Sequence[Path]) -> List[str]:
    words: List[str] = []
    for p in paths:
        with _open_text_auto(p) as f:
            for raw in f:
                s = raw.replace("\ufeff", "").strip()
                if not s or s.startswith("#"):
                    continue
                w = normalize_devanagari(s.split("\t")[0].strip())
                if w and is_bmp_string(w):
                    words.append(w)
    return words


def load_mwes(paths: Sequence[Path]) -> Dict[str, Dict[str, int]]:
    """Extracts MWE continuation transitions (first_word -> {next_word: weight}).

    - 2-word MWE "A B" -> (A, B, weight=45)
    - 3-word MWE "A B C" -> (A, B, weight=35) and (B, C, weight=35)
    - 4+-word MWE -> consecutive pairs (tok[i], tok[i+1], weight=30)
    """
    transitions: Dict[str, Dict[str, int]] = {}
    for p in paths:
        with _open_text_auto(p) as f:
            for raw in f:
                s = raw.replace("\ufeff", "").strip()
                if not s or s.startswith("#"):
                    continue
                tokens = [normalize_devanagari(tok) for tok in s.split() if tok]
                tokens = [tok for tok in tokens if tok and is_bmp_string(tok)]
                if len(tokens) < 2:
                    continue
                if len(tokens) == 2:
                    weight = MWE_WEIGHT_2WORD
                elif len(tokens) == 3:
                    weight = MWE_WEIGHT_3WORD
                else:
                    weight = MWE_WEIGHT_LONGER
                for i in range(len(tokens) - 1):
                    w1, w2 = tokens[i], tokens[i + 1]
                    bucket = transitions.setdefault(w1, {})
                    if weight > bucket.get(w2, 0):
                        bucket[w2] = weight
    return transitions


def load_bigrams_tsv(paths: Sequence[Path], transitions: Dict[str, Dict[str, int]]) -> None:
    """Merges optional explicit bigram TSV files (word1\\tword2\\tweight) into MWE transitions."""
    for p in paths:
        with _open_text_auto(p) as f:
            for raw in f:
                s = raw.replace("\ufeff", "").strip()
                if not s or s.startswith("#"):
                    continue
                cols = s.split("\t") if "\t" in s else _WHITESPACE_RE.split(s)
                if len(cols) < 2:
                    continue
                w1 = normalize_devanagari(cols[0].strip())
                w2 = normalize_devanagari(cols[1].strip())
                if not (w1 and w2 and is_bmp_string(w1) and is_bmp_string(w2)):
                    continue
                wt = max(1, min(100, int(cols[2].strip()))) if (len(cols) >= 3 and cols[2].strip().isdigit()) else 50
                bucket = transitions.setdefault(w1, {})
                if wt > bucket.get(w2, 0):
                    bucket[w2] = wt


# ---------------------------------------------------------------------------
# Section encoders
# ---------------------------------------------------------------------------


def _encode_word_section(
    sorted_words: Sequence[Tuple[bytes, int, int]],
    block_size: int,
) -> bytes:
    """Encodes Section 1 (Word Table): block_count + block_offsets + front-coded blocks."""
    word_count = len(sorted_words)
    if word_count == 0:
        return struct.pack(">I", 0)

    block_count = (word_count + block_size - 1) // block_size
    block_offsets: List[int] = []
    block_data = bytearray()

    for b in range(block_count):
        block_offsets.append(len(block_data))
        start = b * block_size
        end = min(start + block_size, word_count)
        prev_utf8 = b""
        for j, idx in enumerate(range(start, end)):
            w_utf8, freq, flags = sorted_words[idx]
            if j == 0:
                block_data.extend(encode_uvarint(len(w_utf8)))
                block_data.extend(w_utf8)
            else:
                shared = shared_prefix_len(prev_utf8, w_utf8)
                suffix = w_utf8[shared:]
                block_data.extend(encode_uvarint(shared))
                block_data.extend(encode_uvarint(len(suffix)))
                block_data.extend(suffix)
            block_data.extend(struct.pack(">HB", freq, flags))
            prev_utf8 = w_utf8

    header = bytearray()
    header.extend(struct.pack(">I", block_count))
    for off in block_offsets:
        header.extend(struct.pack(">I", off))
    header.extend(block_data)
    return bytes(header)


def _encode_posting_section(
    postings_by_key: Dict[str, Set[int]],
    word_freqs: Sequence[int],
    word_flags: Sequence[int],
    max_postings: int,
    block_size: int,
) -> Tuple[bytes, int]:
    """Encodes a front-coded posting-index section (Sections 2, 3, or 5)."""
    sorted_items: List[Tuple[bytes, List[int]]] = []
    for key_str, id_set in postings_by_key.items():
        if not key_str or not id_set or not is_bmp_string(key_str):
            continue
        if len(id_set) > max_postings:
            # Keep top max_postings (ranked base words before extended, then highest freq),
            # then re-sort ascending by word_id before delta encoding.
            top_ids = sorted(
                id_set,
                key=lambda wid: (bool(word_flags[wid] & FLAG_EXTENDED_VOCABULARY), -word_freqs[wid], wid),
            )[:max_postings]
            top_ids.sort()
        else:
            top_ids = sorted(id_set)
        sorted_items.append((key_str.encode("utf-8"), top_ids))

    if not sorted_items:
        return b"", 0

    sorted_items.sort(key=lambda item: item[0])
    key_count = len(sorted_items)
    block_count = (key_count + block_size - 1) // block_size
    block_offsets: List[int] = []
    block_data = bytearray()

    for b in range(block_count):
        block_offsets.append(len(block_data))
        start = b * block_size
        end = min(start + block_size, key_count)
        prev_key = b""
        for j, idx in enumerate(range(start, end)):
            key_utf8, word_ids = sorted_items[idx]
            if j == 0:
                block_data.extend(encode_uvarint(len(key_utf8)))
                block_data.extend(key_utf8)
            else:
                shared = shared_prefix_len(prev_key, key_utf8)
                suffix = key_utf8[shared:]
                block_data.extend(encode_uvarint(shared))
                block_data.extend(encode_uvarint(len(suffix)))
                block_data.extend(suffix)
            block_data.extend(encode_uvarint(len(word_ids)))
            prev_id = 0
            for p_idx, wid in enumerate(word_ids):
                delta = wid if p_idx == 0 else (wid - prev_id)
                block_data.extend(encode_uvarint(delta))
                prev_id = wid
            prev_key = key_utf8

    out = bytearray()
    out.extend(struct.pack(">II", key_count, block_count))
    for off in block_offsets:
        out.extend(struct.pack(">I", off))
    out.extend(block_data)
    return bytes(out), key_count


def _encode_mwe_section(
    transitions: Dict[str, Dict[str, int]],
    block_size: int,
    max_targets: int = MAX_MWE_TARGETS,
) -> Tuple[bytes, int]:
    """Encodes Section 4 (MWE continuation table)."""
    sorted_items: List[Tuple[bytes, List[Tuple[bytes, int]]]] = []
    for first_word, next_map in transitions.items():
        if not first_word or not next_map or not is_bmp_string(first_word):
            continue
        targets: List[Tuple[bytes, int]] = []
        for tgt, wt in next_map.items():
            if not tgt or not is_bmp_string(tgt):
                continue
            clamped_wt = max(1, min(100, int(wt)))
            targets.append((tgt.encode("utf-8"), clamped_wt))
        if not targets:
            continue
        targets.sort(key=lambda item: (-item[1], item[0]))
        targets = targets[:max_targets]
        sorted_items.append((first_word.encode("utf-8"), targets))

    if not sorted_items:
        return b"", 0

    sorted_items.sort(key=lambda item: item[0])
    key_count = len(sorted_items)
    block_count = (key_count + block_size - 1) // block_size
    block_offsets: List[int] = []
    block_data = bytearray()

    for b in range(block_count):
        block_offsets.append(len(block_data))
        start = b * block_size
        end = min(start + block_size, key_count)
        prev_key = b""
        for j, idx in enumerate(range(start, end)):
            key_utf8, targets = sorted_items[idx]
            if j == 0:
                block_data.extend(encode_uvarint(len(key_utf8)))
                block_data.extend(key_utf8)
            else:
                shared = shared_prefix_len(prev_key, key_utf8)
                suffix = key_utf8[shared:]
                block_data.extend(encode_uvarint(shared))
                block_data.extend(encode_uvarint(len(suffix)))
                block_data.extend(suffix)
            block_data.extend(encode_uvarint(len(targets)))
            for tgt_utf8, wt in targets:
                block_data.extend(encode_uvarint(len(tgt_utf8)))
                block_data.extend(tgt_utf8)
                block_data.append(wt)
            prev_key = key_utf8

    out = bytearray()
    out.extend(struct.pack(">II", key_count, block_count))
    for off in block_offsets:
        out.extend(struct.pack(">I", off))
    out.extend(block_data)
    return bytes(out), key_count


# ---------------------------------------------------------------------------
# Compiler entry point
# ---------------------------------------------------------------------------


TAIL_FINAL = 1 << 23           # a word ends on this transition
TAIL_LAST = 1 << 22            # the last transition of its state
TAIL_TARGET_MASK = (1 << 22) - 1
TAIL_SECTION_HEADER = 12       # word count, transition count, index of the start state
TAIL_LABEL_ZWNJ = 0x80
TAIL_LABEL_ZWJ = 0x81


def tail_labels(word: str) -> Optional[bytes]:
    """The word as the labels of the recognition tail, one byte a character: the Devanagari block
    U+0900..U+097F as its low seven bits, the two joiners as 0x80 and 0x81. ``None`` when the word
    holds a character the tail has no label for."""
    out = bytearray()
    for ch in word:
        code = ord(ch)
        if 0x0900 <= code <= 0x097F:
            out.append(code - 0x0900)
        elif code == 0x200C:
            out.append(TAIL_LABEL_ZWNJ)
        elif code == 0x200D:
            out.append(TAIL_LABEL_ZWJ)
        else:
            return None
    return bytes(out)


def tail_word(labels: bytes) -> str:
    """The word of a label string (:func:`tail_labels` reversed)."""
    return "".join(
        "\u200c" if b == TAIL_LABEL_ZWNJ else "\u200d" if b == TAIL_LABEL_ZWJ else chr(0x0900 + b) for b in labels
    )


def _encode_tail_section(sorted_labels: Sequence[bytes]) -> bytes:
    """Encodes Section 6 (recognition tail): word_count, transition_count, root index, then the
    transitions of a minimal acyclic automaton that accepts exactly the given words.

    A state is a run of transitions, four bytes each: label << 24, TAIL_FINAL when a word ends on the
    transition, TAIL_LAST on the last one of the state, and in the low 22 bits the index of the first
    transition of the next state (0: none; transition 0 is an unused entry). Equal states are stored
    once, which is what makes the automaton minimal: the endings that many words share take the room
    of one. ``AksharBinaryLexicon.withRecognitionTail`` writes the same bytes for the same words.
    """
    transitions: List[int] = [0]
    known: Dict[Tuple[int, ...], int] = {}

    def state(lo: int, hi: int, depth: int) -> int:
        # The state that reads what is left of sorted_labels[lo:hi] after ``depth`` labels they share.
        if lo < hi and len(sorted_labels[lo]) == depth:
            lo += 1
        if lo >= hi:
            return 0
        out: List[int] = []
        i = lo
        while i < hi:
            label = sorted_labels[i][depth]
            j = i + 1
            while j < hi and sorted_labels[j][depth] == label:
                j += 1
            ends = TAIL_FINAL if len(sorted_labels[i]) == depth + 1 else 0
            out.append((label << 24) | ends | state(i, j, depth + 1))
            i = j
        out[-1] |= TAIL_LAST
        key = tuple(out)
        at = known.get(key)
        if at is None:
            at = len(transitions)
            known[key] = at
            transitions.extend(out)
        return at

    root = state(0, len(sorted_labels), 0)
    if len(transitions) > TAIL_TARGET_MASK:
        raise ValueError(f"Recognition tail too large: {len(transitions)} transitions")
    return struct.pack(">III", len(sorted_labels), len(transitions), root) + struct.pack(
        f">{len(transitions)}I", *transitions
    )


def compile_akd_bytes(
    entries: Dict[str, Tuple[int, int]],
    mwe_transitions: Optional[Dict[str, Dict[str, int]]] = None,
    provenance_tag: str = "",
    block_size: int = AKD_DEFAULT_BLOCK_SIZE,
    include_roman: bool = True,
    include_skeleton: bool = True,
    include_deva_skeleton: bool = True,
    recognition_tail: Iterable[str] = (),
) -> Tuple[bytes, Dict[str, Any]]:
    """Compiles a word lexicon and optional MWE table into AKD1 v1 binary bytes."""
    if block_size <= 0 or block_size > 65535:
        raise ValueError(f"Invalid block_size: {block_size}")

    # Filter to valid BMP strings and sort strictly by UTF-8 byte order (= UTF-16 order on BMP)
    normalized_entries: Dict[str, Tuple[int, int]] = {}
    for raw_w, (freq, flags) in entries.items():
        w = normalize_devanagari(raw_w)
        if not w or not is_bmp_string(w):
            continue
        cf = max(1, min(MAX_FREQUENCY, int(freq)))
        cfl = int(flags) & 0xFF
        if w in normalized_entries:
            of, ofl = normalized_entries[w]
            # If either entry is ranked (not extended), keep the ranked status
            merged_flags = ofl | cfl
            if not (ofl & FLAG_EXTENDED_VOCABULARY) or not (cfl & FLAG_EXTENDED_VOCABULARY):
                merged_flags &= ~FLAG_EXTENDED_VOCABULARY
            normalized_entries[w] = (max(of, cf), merged_flags)
        else:
            normalized_entries[w] = (cf, cfl)

    sorted_word_records: List[Tuple[str, bytes, int, int]] = [
        (w, w.encode("utf-8"), freq, flags)
        for w, (freq, flags) in normalized_entries.items()
    ]
    sorted_word_records.sort(key=lambda r: r[1])

    word_count = len(sorted_word_records)
    word_freqs = [r[2] for r in sorted_word_records]
    word_flags = [r[3] for r in sorted_word_records]

    roman_postings: Dict[str, Set[int]] = {}
    skeleton_postings: Dict[str, Set[int]] = {}
    deva_skeleton_postings: Dict[str, Set[int]] = {}

    for word_id, (word, _w_utf8, _freq, _flags) in enumerate(sorted_word_records):
        if include_roman or include_skeleton:
            r = romanize(word)
            has_ksha = KSHA_SEQ in word
            lk_chat = loose_key(r, x_as_ksh=False)
            word_lks: List[str] = []
            if lk_chat:
                word_lks.append(lk_chat)
            if has_ksha:
                lk_skt = loose_key(r, x_as_ksh=True)
                if lk_skt and lk_skt not in word_lks:
                    word_lks.append(lk_skt)
            for lk in word_lks:
                if include_roman:
                    roman_postings.setdefault(lk, set()).add(word_id)
                if include_skeleton:
                    sk = skeleton(lk)
                    if sk:
                        skeleton_postings.setdefault(sk, set()).add(word_id)

        if include_deva_skeleton:
            dsk = devanagari_skeleton(word)
            if dsk:
                deva_skeleton_postings.setdefault(dsk, set()).add(word_id)

    # Encode sections sequentially after the 48-byte header
    payload = bytearray()
    header_flags = 0

    word_section_offset = AKD_HEADER_SIZE
    word_section_bytes = _encode_word_section(
        [(r[1], r[2], r[3]) for r in sorted_word_records],
        block_size=block_size,
    )
    payload.extend(word_section_bytes)

    roman_section_offset = 0
    roman_key_count = 0
    roman_section_bytes = b""
    if include_roman and roman_postings:
        roman_section_bytes, roman_key_count = _encode_posting_section(
            roman_postings, word_freqs, word_flags, MAX_ROMAN_POSTINGS, block_size
        )
        if roman_key_count > 0:
            roman_section_offset = AKD_HEADER_SIZE + len(payload)
            payload.extend(roman_section_bytes)
            header_flags |= HEADER_FLAG_ROMAN_INDEX

    skeleton_section_offset = 0
    skeleton_key_count = 0
    skeleton_section_bytes = b""
    if include_skeleton and skeleton_postings:
        skeleton_section_bytes, skeleton_key_count = _encode_posting_section(
            skeleton_postings, word_freqs, word_flags, MAX_SKELETON_POSTINGS, block_size
        )
        if skeleton_key_count > 0:
            skeleton_section_offset = AKD_HEADER_SIZE + len(payload)
            payload.extend(skeleton_section_bytes)
            header_flags |= HEADER_FLAG_SKELETON_INDEX

    mwe_section_offset = 0
    mwe_key_count = 0
    mwe_section_bytes = b""
    if mwe_transitions:
        mwe_section_bytes, mwe_key_count = _encode_mwe_section(
            mwe_transitions, block_size=block_size, max_targets=MAX_MWE_TARGETS
        )
        if mwe_key_count > 0:
            mwe_section_offset = AKD_HEADER_SIZE + len(payload)
            payload.extend(mwe_section_bytes)
            header_flags |= HEADER_FLAG_MWE_TABLE

    deva_skeleton_section_offset = 0
    deva_skeleton_key_count = 0
    deva_skeleton_section_bytes = b""
    if include_deva_skeleton and deva_skeleton_postings:
        deva_skeleton_section_bytes, deva_skeleton_key_count = _encode_posting_section(
            deva_skeleton_postings, word_freqs, word_flags, MAX_DEVA_SKELETON_POSTINGS, block_size
        )
        if deva_skeleton_key_count > 0:
            deva_skeleton_section_offset = AKD_HEADER_SIZE + len(payload)
            payload.extend(deva_skeleton_section_bytes)
            header_flags |= HEADER_FLAG_DEVA_SKELETON_INDEX

    provenance_offset = 0
    prov_bytes = b""
    if provenance_tag:
        prov_utf8 = provenance_tag.encode("utf-8")
        if len(prov_utf8) > 65535:
            raise ValueError("provenance_tag exceeds uint16 max byte length (65535)")
        provenance_offset = AKD_HEADER_SIZE + len(payload)
        prov_bytes = struct.pack(">H", len(prov_utf8)) + prov_utf8
        payload.extend(prov_bytes)

    # Section 6: words that are recognized and nothing more. A word with a record is left out.
    tail_section_offset = 0
    tail_candidates = {
        w for w in (normalize_devanagari(raw) for raw in recognition_tail) if w and w not in normalized_entries
    }
    tail_labelled = {labels for labels in (tail_labels(w) for w in tail_candidates) if labels}
    tail_skipped = len(tail_candidates) - len(tail_labelled)
    tail_sorted = sorted(tail_labelled)
    tail_section_bytes = b""
    if tail_sorted:
        tail_section_offset = AKD_HEADER_SIZE + len(payload)
        tail_section_bytes = _encode_tail_section(tail_sorted)
        payload.extend(tail_section_bytes)
        header_flags |= HEADER_FLAG_RECOGNITION_TAIL

    payload_bytes = bytes(payload)
    payload_crc32 = zlib.crc32(payload_bytes) & 0xFFFFFFFF

    header_bytes = AKD_HEADER_STRUCT.pack(
        AKD_MAGIC,
        AKD_VERSION,
        block_size,
        header_flags,
        word_count,
        word_section_offset,
        roman_section_offset,
        skeleton_section_offset,
        mwe_section_offset,
        deva_skeleton_section_offset,
        provenance_offset,
        payload_crc32,
        tail_section_offset,
    )
    assert len(header_bytes) == AKD_HEADER_SIZE

    full_bytes = header_bytes + payload_bytes
    stats = {
        "word_count": word_count,
        "header_flags": header_flags,
        "total_bytes": len(full_bytes),
        "word_section_bytes": len(word_section_bytes),
        "roman_key_count": roman_key_count,
        "roman_section_bytes": len(roman_section_bytes),
        "skeleton_key_count": skeleton_key_count,
        "skeleton_section_bytes": len(skeleton_section_bytes),
        "mwe_key_count": mwe_key_count,
        "mwe_section_bytes": len(mwe_section_bytes),
        "deva_skeleton_key_count": deva_skeleton_key_count,
        "deva_skeleton_section_bytes": len(deva_skeleton_section_bytes),
        "provenance_bytes": len(prov_bytes),
        "recognition_tail_words": len(tail_sorted),
        "recognition_tail_bytes": len(tail_section_bytes),
        "recognition_tail_skipped": tail_skipped,
        "payload_crc32": payload_crc32,
    }
    return full_bytes, stats


def compile_akd_from_files(
    output_path: Path,
    base_tsv: Optional[Path] = None,
    mwes: Sequence[Path] = (),
    bigrams_tsvs: Sequence[Path] = (),
    provenance_tag: str = "",
    block_size: int = AKD_DEFAULT_BLOCK_SIZE,
    recognition_tail: Optional[Path] = None,
) -> Dict[str, Any]:
    """Compiles a dictionary TSV, with optional continuation tables, into an .akd file.

    ``recognition_tail`` is a word list (one word a line, plain or gzip): words the keyboard knows
    and never offers. They get no weight, no flags and no Roman key.

    Every weight and every flag comes from the TSV. This tool adds no word and sets no weight of
    its own: the Nepali lexicon is weighted and classified in ``nepali_lexicon.py``.
    """
    entries: Dict[str, Tuple[int, int]] = {}
    if base_tsv is not None:
        entries = load_base_tsv(base_tsv)

    mwe_transitions: Dict[str, Dict[str, int]] = {}
    if mwes:
        mwe_transitions = load_mwes(mwes)
    if bigrams_tsvs:
        load_bigrams_tsv(bigrams_tsvs, mwe_transitions)

    akd_bytes, stats = compile_akd_bytes(
        entries=entries,
        mwe_transitions=mwe_transitions,
        provenance_tag=provenance_tag,
        block_size=block_size,
        recognition_tail=load_word_list([recognition_tail]) if recognition_tail is not None else (),
    )

    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_bytes(akd_bytes)

    stats["base_word_count"] = len(entries)
    stats["gzip_bytes"] = len(gzip.compress(akd_bytes, compresslevel=9, mtime=0))
    return stats


# ---------------------------------------------------------------------------
# Built-in AKD1 binary reader & full verifier
# ---------------------------------------------------------------------------


class AkdReader:
    """Block-binary-search reader for AKD1 v1 binary lexicon files."""

    def __init__(self, data: bytes) -> None:
        if len(data) < AKD_HEADER_SIZE:
            raise ValueError(f"AKD file too short ({len(data)} < {AKD_HEADER_SIZE} bytes)")
        (
            magic,
            version,
            block_size,
            header_flags,
            word_count,
            word_section_offset,
            roman_section_offset,
            skeleton_section_offset,
            mwe_section_offset,
            deva_skeleton_section_offset,
            provenance_offset,
            payload_crc32,
            tail_section_offset,
        ) = AKD_HEADER_STRUCT.unpack_from(data, 0)

        if magic != AKD_MAGIC:
            raise ValueError(f"Invalid AKD magic: {magic!r} != {AKD_MAGIC!r}")
        if version != AKD_VERSION:
            raise ValueError(f"Unsupported AKD version: {version}")
        if block_size <= 0:
            raise ValueError(f"Invalid block_size: {block_size}")
        if bool(header_flags & HEADER_FLAG_RECOGNITION_TAIL) != (tail_section_offset > 0):
            raise ValueError("HEADER_FLAG_RECOGNITION_TAIL inconsistent with the recognition tail offset")

        actual_crc32 = zlib.crc32(data[AKD_HEADER_SIZE:]) & 0xFFFFFFFF
        if actual_crc32 != payload_crc32:
            raise ValueError(
                f"AKD payload CRC32 mismatch: expected 0x{payload_crc32:08x}, got 0x{actual_crc32:08x}"
            )

        self.data = data
        self.view = memoryview(data)
        self.version = version
        self.block_size = block_size
        self.header_flags = header_flags
        self.word_count = word_count
        self.word_section_offset = word_section_offset
        self.roman_section_offset = roman_section_offset
        self.skeleton_section_offset = skeleton_section_offset
        self.mwe_section_offset = mwe_section_offset
        self.deva_skeleton_section_offset = deva_skeleton_section_offset
        self.provenance_offset = provenance_offset
        self.payload_crc32 = payload_crc32
        self.tail_section_offset = tail_section_offset

        self.word_block_count = struct.unpack_from(">I", data, word_section_offset)[0]
        self.word_block_offsets_start = word_section_offset + 4
        self.word_block_data_start = word_section_offset + 4 + 4 * self.word_block_count

        self.provenance = self._read_provenance() if provenance_offset > 0 else ""

    @classmethod
    def from_path(cls, path: Path) -> "AkdReader":
        return cls(path.read_bytes())

    def tail_words(self) -> List[str]:
        """Every word of the recognition tail, in label order; checks the section while reading."""
        if self.tail_section_offset == 0:
            return []
        off = self.tail_section_offset
        if off < AKD_HEADER_SIZE or off + TAIL_SECTION_HEADER > len(self.data):
            raise ValueError("Recognition tail offset outside the file")
        count, transition_count, root = struct.unpack_from(">III", self.data, off)
        start = off + TAIL_SECTION_HEADER
        if transition_count > TAIL_TARGET_MASK or start + 4 * transition_count > len(self.data):
            raise ValueError("Recognition tail exceeds the file")
        if count <= 0 or not 0 < root < transition_count:
            raise ValueError(f"Recognition tail: {count} words, root {root} of {transition_count} transitions")
        transitions = struct.unpack_from(f">{transition_count}I", self.data, start)
        found: List[bytes] = []
        # Depth first: a word that ends on a transition, then the words below it, then the next
        # transition of the same state. The compiler stores a state after the states it leads to,
        # so a target lies before the transition that names it and the walk cannot loop.
        stack: List[Tuple[int, bytes]] = [(root, b"")]
        while stack:
            at, prefix = stack.pop()
            if at >= transition_count:
                raise ValueError("Recognition tail: a state runs past the last transition")
            transition = transitions[at]
            text = prefix + bytes((transition >> 24,))
            if not transition & TAIL_LAST:
                stack.append((at + 1, prefix))
            if transition & TAIL_FINAL:
                found.append(text)
            target = transition & TAIL_TARGET_MASK
            if target:
                if target >= at:
                    raise ValueError("Recognition tail: a transition points forward")
                stack.append((target, text))
            elif not transition & TAIL_FINAL:
                raise ValueError("Recognition tail: a path ends without a word")
            if len(found) > count:
                break
        if len(found) != count:
            raise ValueError(f"Recognition tail holds another number of words than its header says ({count})")
        if any(found[k] >= found[k + 1] for k in range(len(found) - 1)):
            raise ValueError("Recognition tail: words are not in strictly ascending label order")
        return [tail_word(labels) for labels in found]

    def _read_provenance(self) -> str:
        plen = struct.unpack_from(">H", self.data, self.provenance_offset)[0]
        start = self.provenance_offset + 2
        end = start + plen
        if end > len(self.data):
            raise ValueError("Truncated provenance footer")
        return self.data[start:end].decode("utf-8")

    def _word_block_offset(self, block_idx: int) -> int:
        rel = struct.unpack_from(">I", self.data, self.word_block_offsets_start + 4 * block_idx)[0]
        return self.word_block_data_start + rel

    def _word_block_first_key(self, block_idx: int) -> bytes:
        pos = self._word_block_offset(block_idx)
        wlen, pos = decode_uvarint(self.view, pos)
        return self.data[pos : pos + wlen]

    def _decode_word_block(self, block_idx: int) -> List[Tuple[bytes, int, int]]:
        pos = self._word_block_offset(block_idx)
        start_id = block_idx * self.block_size
        count = min(self.block_size, self.word_count - start_id)
        out: List[Tuple[bytes, int, int]] = []
        prev = b""
        for j in range(count):
            if j == 0:
                wlen, pos = decode_uvarint(self.view, pos)
                w_bytes = self.data[pos : pos + wlen]
                pos += wlen
            else:
                shared, pos = decode_uvarint(self.view, pos)
                slen, pos = decode_uvarint(self.view, pos)
                w_bytes = prev[:shared] + self.data[pos : pos + slen]
                pos += slen
            freq, flags = struct.unpack_from(">HB", self.data, pos)
            pos += 3
            out.append((w_bytes, freq, flags))
            prev = w_bytes
        return out

    def get_word_by_id(self, word_id: int) -> Tuple[str, int, int]:
        if word_id < 0 or word_id >= self.word_count:
            raise IndexError(f"word_id out of range: {word_id}")
        b_idx = word_id // self.block_size
        in_block = word_id % self.block_size
        w_bytes, freq, flags = self._decode_word_block(b_idx)[in_block]
        return w_bytes.decode("utf-8"), freq, flags

    def iter_words(self) -> Iterator[Tuple[str, int, int]]:
        """Yields all (word, freq, flags) entries in canonical UTF-8 sorted order."""
        for b_idx in range(self.word_block_count):
            for w_bytes, freq, flags in self._decode_word_block(b_idx):
                yield w_bytes.decode("utf-8"), freq, flags

    def lookup_word(self, word: str) -> Optional[Tuple[int, int, int]]:
        """Binary-searches Section 1 for canonical word; returns (word_id, freq, flags) or None."""
        if self.word_count == 0 or not word:
            return None
        target = normalize_devanagari(word).encode("utf-8")
        lo, hi = 0, self.word_block_count - 1
        candidate_block = -1
        while lo <= hi:
            mid = (lo + hi) // 2
            first_key = self._word_block_first_key(mid)
            if first_key <= target:
                candidate_block = mid
                lo = mid + 1
            else:
                hi = mid - 1
        if candidate_block < 0:
            return None
        entries = self._decode_word_block(candidate_block)
        base_id = candidate_block * self.block_size
        for j, (w_bytes, freq, flags) in enumerate(entries):
            if w_bytes == target:
                return base_id + j, freq, flags
            if w_bytes > target:
                return None
        return None

    def prefix_search(self, prefix: str, limit: int = 20) -> List[Tuple[str, int, int]]:
        """Binary-searches Section 1 for words starting with prefix; returns top matches by (-freq, word)."""
        if self.word_count == 0 or not prefix or limit <= 0:
            return []
        target = normalize_devanagari(prefix).encode("utf-8")
        # Find first block that could contain target (the last block with first_key < target, or 0)
        lo, hi = 0, self.word_block_count - 1
        start_block = 0
        while lo <= hi:
            mid = (lo + hi) // 2
            if self._word_block_first_key(mid) < target:
                start_block = mid
                lo = mid + 1
            else:
                hi = mid - 1

        matches: List[Tuple[str, int, int]] = []
        for b in range(start_block, self.word_block_count):
            entries = self._decode_word_block(b)
            for w_bytes, freq, flags in entries:
                if w_bytes < target:
                    continue
                if w_bytes.startswith(target):
                    matches.append((w_bytes.decode("utf-8"), freq, flags))
                else:
                    matches.sort(key=lambda item: (-item[1], item[0]))
                    return matches[:limit]
        matches.sort(key=lambda item: (-item[1], item[0]))
        return matches[:limit]

    def _lookup_posting_section(self, section_offset: int, key_utf8: bytes) -> List[int]:
        if section_offset == 0 or not key_utf8:
            return []
        key_count, block_count = struct.unpack_from(">II", self.data, section_offset)
        if key_count == 0 or block_count == 0:
            return []
        offsets_start = section_offset + 8
        data_start = offsets_start + 4 * block_count

        def block_first_key(b_idx: int) -> bytes:
            rel = struct.unpack_from(">I", self.data, offsets_start + 4 * b_idx)[0]
            p = data_start + rel
            klen, p = decode_uvarint(self.view, p)
            return self.data[p : p + klen]

        lo, hi = 0, block_count - 1
        cand_block = -1
        while lo <= hi:
            mid = (lo + hi) // 2
            if block_first_key(mid) <= key_utf8:
                cand_block = mid
                lo = mid + 1
            else:
                hi = mid - 1
        if cand_block < 0:
            return []

        rel = struct.unpack_from(">I", self.data, offsets_start + 4 * cand_block)[0]
        pos = data_start + rel
        count = min(self.block_size, key_count - cand_block * self.block_size)
        prev_key = b""
        for j in range(count):
            if j == 0:
                klen, pos = decode_uvarint(self.view, pos)
                k_bytes = self.data[pos : pos + klen]
                pos += klen
            else:
                shared, pos = decode_uvarint(self.view, pos)
                slen, pos = decode_uvarint(self.view, pos)
                k_bytes = prev_key[:shared] + self.data[pos : pos + slen]
                pos += slen
            pcount, pos = decode_uvarint(self.view, pos)
            if k_bytes == key_utf8:
                ids: List[int] = []
                cur_id = 0
                for p_idx in range(pcount):
                    delta, pos = decode_uvarint(self.view, pos)
                    cur_id = delta if p_idx == 0 else (cur_id + delta)
                    ids.append(cur_id)
                return ids
            # Skip postings
            for _ in range(pcount):
                _, pos = decode_uvarint(self.view, pos)
            if k_bytes > key_utf8:
                return []
            prev_key = k_bytes
        return []

    def lookup_roman(self, latin: str) -> List[Tuple[str, int, int]]:
        if self.roman_section_offset == 0:
            return []
        ids: Set[int] = set()
        for lk in loose_keys(latin):
            ids.update(self._lookup_posting_section(self.roman_section_offset, lk.encode("utf-8")))
        res = [self.get_word_by_id(wid) for wid in ids]
        res.sort(key=lambda item: (-item[1], item[0]))
        return res

    def lookup_skeleton(self, latin: str) -> List[Tuple[str, int, int]]:
        if self.skeleton_section_offset == 0:
            return []
        ids: Set[int] = set()
        for lk in loose_keys(latin):
            sk = skeleton(lk)
            ids.update(self._lookup_posting_section(self.skeleton_section_offset, sk.encode("utf-8")))
        res = [self.get_word_by_id(wid) for wid in ids]
        res.sort(key=lambda item: (-item[1], item[0]))
        return res

    def lookup_deva_skeleton(self, word: str) -> List[Tuple[str, int, int]]:
        if self.deva_skeleton_section_offset == 0:
            return []
        dsk = devanagari_skeleton(word)
        if not dsk:
            return []
        ids = self._lookup_posting_section(self.deva_skeleton_section_offset, dsk.encode("utf-8"))
        res = [self.get_word_by_id(wid) for wid in ids]
        res.sort(key=lambda item: (-item[1], item[0]))
        return res

    def lookup_mwe(self, first_word: str) -> List[Tuple[str, int]]:
        if self.mwe_section_offset == 0 or not first_word:
            return []
        key_utf8 = normalize_devanagari(first_word).encode("utf-8")
        key_count, block_count = struct.unpack_from(">II", self.data, self.mwe_section_offset)
        if key_count == 0 or block_count == 0:
            return []
        offsets_start = self.mwe_section_offset + 8
        data_start = offsets_start + 4 * block_count

        def block_first_key(b_idx: int) -> bytes:
            rel = struct.unpack_from(">I", self.data, offsets_start + 4 * b_idx)[0]
            p = data_start + rel
            klen, p = decode_uvarint(self.view, p)
            return self.data[p : p + klen]

        lo, hi = 0, block_count - 1
        cand_block = -1
        while lo <= hi:
            mid = (lo + hi) // 2
            if block_first_key(mid) <= key_utf8:
                cand_block = mid
                lo = mid + 1
            else:
                hi = mid - 1
        if cand_block < 0:
            return []

        rel = struct.unpack_from(">I", self.data, offsets_start + 4 * cand_block)[0]
        pos = data_start + rel
        count = min(self.block_size, key_count - cand_block * self.block_size)
        prev_key = b""
        for j in range(count):
            if j == 0:
                klen, pos = decode_uvarint(self.view, pos)
                k_bytes = self.data[pos : pos + klen]
                pos += klen
            else:
                shared, pos = decode_uvarint(self.view, pos)
                slen, pos = decode_uvarint(self.view, pos)
                k_bytes = prev_key[:shared] + self.data[pos : pos + slen]
                pos += slen
            tcount, pos = decode_uvarint(self.view, pos)
            if k_bytes == key_utf8:
                targets: List[Tuple[str, int]] = []
                for _ in range(tcount):
                    tlen, pos = decode_uvarint(self.view, pos)
                    t_str = self.data[pos : pos + tlen].decode("utf-8")
                    pos += tlen
                    wt = self.data[pos]
                    pos += 1
                    targets.append((t_str, wt))
                return targets
            for _ in range(tcount):
                tlen, pos = decode_uvarint(self.view, pos)
                pos += tlen + 1
            if k_bytes > key_utf8:
                return []
            prev_key = k_bytes
        return []


def verify_akd(path: Path) -> Dict[str, Any]:
    """Performs exhaustive structural, CRC32, block-decoding, and lookup verification of an AKD1 file."""
    reader = AkdReader.from_path(path)
    data = reader.data
    view = reader.view

    # 1. Verify Section 1 (Word Table) exhaustively
    expected_blocks = (reader.word_count + reader.block_size - 1) // reader.block_size if reader.word_count else 0
    if reader.word_block_count != expected_blocks:
        raise ValueError(f"Word block_count mismatch: {reader.word_block_count} != {expected_blocks}")

    decoded_words: List[Tuple[str, int, int]] = []
    prev_word_bytes: Optional[bytes] = None
    for b in range(reader.word_block_count):
        block_entries = reader._decode_word_block(b)
        for w_bytes, freq, flags in block_entries:
            if prev_word_bytes is not None and w_bytes <= prev_word_bytes:
                raise ValueError(f"Word table not strictly sorted at block {b}: {w_bytes!r} <= {prev_word_bytes!r}")
            if not (1 <= freq <= MAX_FREQUENCY):
                raise ValueError(f"Word frequency out of 1..{MAX_FREQUENCY}: {freq}")
            w_str = w_bytes.decode("utf-8")
            if not is_bmp_string(w_str):
                raise ValueError(f"Non-BMP word found in AKD1 table: {w_str!r}")
            decoded_words.append((w_str, freq, flags))
            prev_word_bytes = w_bytes

    if len(decoded_words) != reader.word_count:
        raise ValueError(f"Decoded word count mismatch: {len(decoded_words)} != {reader.word_count}")

    # 2. Helper to exhaustively verify any posting-index section
    def verify_posting_section(name: str, offset: int, max_postings: int) -> Tuple[int, Optional[bytes]]:
        if offset == 0:
            return 0, None
        key_count, block_count = struct.unpack_from(">II", data, offset)
        exp_b = (key_count + reader.block_size - 1) // reader.block_size if key_count else 0
        if block_count != exp_b:
            raise ValueError(f"{name}: block_count mismatch {block_count} != {exp_b}")
        offsets_start = offset + 8
        data_start = offsets_start + 4 * block_count
        prev_key_global: Optional[bytes] = None
        sample_key: Optional[bytes] = None
        seen_keys = 0
        for b in range(block_count):
            rel = struct.unpack_from(">I", data, offsets_start + 4 * b)[0]
            pos = data_start + rel
            count = min(reader.block_size, key_count - b * reader.block_size)
            prev_key_in_block = b""
            for j in range(count):
                if j == 0:
                    klen, pos = decode_uvarint(view, pos)
                    k_bytes = data[pos : pos + klen]
                    pos += klen
                else:
                    shared, pos = decode_uvarint(view, pos)
                    slen, pos = decode_uvarint(view, pos)
                    k_bytes = prev_key_in_block[:shared] + data[pos : pos + slen]
                    pos += slen
                k_bytes.decode("utf-8")
                if prev_key_global is not None and k_bytes <= prev_key_global:
                    raise ValueError(f"{name}: unsorted key {k_bytes!r} <= {prev_key_global!r}")
                pcount, pos = decode_uvarint(view, pos)
                if pcount <= 0 or pcount > max_postings:
                    raise ValueError(f"{name}: invalid posting count {pcount} (max {max_postings})")
                cur_id = 0
                for p_idx in range(pcount):
                    delta, pos = decode_uvarint(view, pos)
                    if p_idx > 0 and delta <= 0:
                        raise ValueError(f"{name}: non-ascending posting delta {delta}")
                    cur_id = delta if p_idx == 0 else (cur_id + delta)
                    if cur_id >= reader.word_count:
                        raise ValueError(f"{name}: word_id {cur_id} >= word_count {reader.word_count}")
                if sample_key is None:
                    sample_key = k_bytes
                prev_key_global = k_bytes
                prev_key_in_block = k_bytes
                seen_keys += 1
        if seen_keys != key_count:
            raise ValueError(f"{name}: decoded key_count {seen_keys} != {key_count}")
        return key_count, sample_key

    # Check header_flags match section presence
    if bool(reader.header_flags & HEADER_FLAG_ROMAN_INDEX) != (reader.roman_section_offset > 0):
        raise ValueError("HEADER_FLAG_ROMAN_INDEX inconsistent with roman_section_offset")
    if bool(reader.header_flags & HEADER_FLAG_SKELETON_INDEX) != (reader.skeleton_section_offset > 0):
        raise ValueError("HEADER_FLAG_SKELETON_INDEX inconsistent with skeleton_section_offset")
    if bool(reader.header_flags & HEADER_FLAG_MWE_TABLE) != (reader.mwe_section_offset > 0):
        raise ValueError("HEADER_FLAG_MWE_TABLE inconsistent with mwe_section_offset")
    if bool(reader.header_flags & HEADER_FLAG_DEVA_SKELETON_INDEX) != (reader.deva_skeleton_section_offset > 0):
        raise ValueError("HEADER_FLAG_DEVA_SKELETON_INDEX inconsistent with deva_skeleton_section_offset")

    roman_keys, sample_roman = verify_posting_section(
        "Section 2 (Roman)", reader.roman_section_offset, MAX_ROMAN_POSTINGS
    )
    skel_keys, sample_skel = verify_posting_section(
        "Section 3 (Skeleton)", reader.skeleton_section_offset, MAX_SKELETON_POSTINGS
    )
    deva_skel_keys, sample_deva_skel = verify_posting_section(
        "Section 5 (DevaSkeleton)", reader.deva_skeleton_section_offset, MAX_DEVA_SKELETON_POSTINGS
    )

    # 3. Verify Section 4 (MWE Table) exhaustively
    mwe_keys = 0
    sample_mwe_key: Optional[str] = None
    if reader.mwe_section_offset > 0:
        key_count, block_count = struct.unpack_from(">II", data, reader.mwe_section_offset)
        exp_b = (key_count + reader.block_size - 1) // reader.block_size if key_count else 0
        if block_count != exp_b:
            raise ValueError(f"Section 4 (MWE): block_count mismatch {block_count} != {exp_b}")
        offsets_start = reader.mwe_section_offset + 8
        data_start = offsets_start + 4 * block_count
        prev_key_global = None
        for b in range(block_count):
            rel = struct.unpack_from(">I", data, offsets_start + 4 * b)[0]
            pos = data_start + rel
            count = min(reader.block_size, key_count - b * reader.block_size)
            prev_key_in_block = b""
            for j in range(count):
                if j == 0:
                    klen, pos = decode_uvarint(view, pos)
                    k_bytes = data[pos : pos + klen]
                    pos += klen
                else:
                    shared, pos = decode_uvarint(view, pos)
                    slen, pos = decode_uvarint(view, pos)
                    k_bytes = prev_key_in_block[:shared] + data[pos : pos + slen]
                    pos += slen
                k_str = k_bytes.decode("utf-8")
                if prev_key_global is not None and k_bytes <= prev_key_global:
                    raise ValueError(f"Section 4 (MWE): unsorted key {k_bytes!r}")
                tcount, pos = decode_uvarint(view, pos)
                if tcount <= 0 or tcount > MAX_MWE_TARGETS:
                    raise ValueError(f"Section 4 (MWE): invalid target count {tcount}")
                for _ in range(tcount):
                    tlen, pos = decode_uvarint(view, pos)
                    data[pos : pos + tlen].decode("utf-8")
                    pos += tlen
                    wt = data[pos]
                    pos += 1
                    if not (1 <= wt <= 100):
                        raise ValueError(f"Section 4 (MWE): weight out of 1..100: {wt}")
                if sample_mwe_key is None:
                    sample_mwe_key = k_str
                prev_key_global = k_bytes
                prev_key_in_block = k_bytes
                mwe_keys += 1
        if mwe_keys != key_count:
            raise ValueError(f"Section 4 (MWE): decoded key_count {mwe_keys} != {key_count}")

    # 4. Spot-check live binary-search lookups across all present sections
    if decoded_words:
        sample_indices = sorted({0, len(decoded_words) // 2, len(decoded_words) - 1})
        for idx in sample_indices:
            w, freq, flags = decoded_words[idx]
            hit = reader.lookup_word(w)
            if hit != (idx, freq, flags):
                raise ValueError(f"Exact lookup mismatch for {w!r}: expected {(idx, freq, flags)}, got {hit}")
            pref = w[:1]
            pref_hits = reader.prefix_search(pref, limit=5)
            if not pref_hits or not all(item[0].startswith(pref) for item in pref_hits):
                raise ValueError(f"Prefix lookup failed for {pref!r}")

    if sample_roman is not None:
        if not reader._lookup_posting_section(reader.roman_section_offset, sample_roman):
            raise ValueError("Section 2 spot-check lookup returned empty")
    if sample_skel is not None:
        if not reader._lookup_posting_section(reader.skeleton_section_offset, sample_skel):
            raise ValueError("Section 3 spot-check lookup returned empty")
    if sample_deva_skel is not None:
        if not reader._lookup_posting_section(reader.deva_skeleton_section_offset, sample_deva_skel):
            raise ValueError("Section 5 spot-check lookup returned empty")
    if sample_mwe_key is not None:
        if not reader.lookup_mwe(sample_mwe_key):
            raise ValueError("Section 4 MWE spot-check lookup returned empty")

    # 5. Verify Section 6 (recognition tail): sorted, decodable, and no word that has a record.
    tail = reader.tail_words()
    for word in tail:
        if reader.lookup_word(word) is not None:
            raise ValueError(f"Recognition tail repeats a word of the word table: {word!r}")

    return {
        "valid": True,
        "recognition_tail_words": len(tail),
        "version": reader.version,
        "block_size": reader.block_size,
        "header_flags": reader.header_flags,
        "word_count": reader.word_count,
        "roman_key_count": roman_keys,
        "skeleton_key_count": skel_keys,
        "mwe_key_count": mwe_keys,
        "deva_skeleton_key_count": deva_skel_keys,
        "provenance": reader.provenance,
        "payload_crc32": f"0x{reader.payload_crc32:08x}",
        "bytes": len(data),
        "gzip_bytes": len(gzip.compress(data, compresslevel=9)),
    }


# ---------------------------------------------------------------------------
# CLI
# ---------------------------------------------------------------------------


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Compile or verify Akshar Compact Binary Lexicon (AKD1 v1) files."
    )
    parser.add_argument(
        "--base-tsv",
        type=Path,
        default=None,
        help="Path to frequency-ranked base Akshar TSV dictionary (e.g. akshar_ne_v1.tsv).",
    )
    parser.add_argument(
        "--mwes",
        type=Path,
        action="append",
        default=[],
        help="Repeatable path to a multi-word expression list (.txt) for the Section 4 continuation table.",
    )
    parser.add_argument(
        "--bigrams",
        type=Path,
        action="append",
        default=[],
        help="Repeatable path to optional bigram TSV (word1\\tword2\\tweight) merged into Section 4.",
    )
    parser.add_argument(
        "--provenance-tag",
        type=str,
        default="",
        help="Short UTF-8 provenance identifier written into the AKD1 provenance footer.",
    )
    parser.add_argument(
        "--recognition-tail",
        type=Path,
        default=None,
        help="Word list (plain or gzip) of words that are recognized and never offered (Section 6).",
    )
    parser.add_argument(
        "--block-size",
        type=int,
        default=AKD_DEFAULT_BLOCK_SIZE,
        help=f"Entries per front-coded block (default: {AKD_DEFAULT_BLOCK_SIZE}).",
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=None,
        help="Output .akd file path.",
    )
    parser.add_argument(
        "--verify",
        type=Path,
        default=None,
        help="Verify an existing .akd file instead of compiling.",
    )
    return parser.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    if args.verify is not None:
        info = verify_akd(args.verify)
        print(
            f"[AKD VERIFY OK] {args.verify}: {info['word_count']:,} words, "
            f"roman={info['roman_key_count']:,}, skel={info['skeleton_key_count']:,}, "
            f"mwe={info['mwe_key_count']:,}, deva_skel={info['deva_skeleton_key_count']:,}, "
            f"tail={info['recognition_tail_words']:,}, "
            f"raw={info['bytes']:,} B, gzip={info['gzip_bytes']:,} B, "
            f"crc32={info['payload_crc32']}, provenance={info['provenance']!r}"
        )
        return 0

    if args.output is None:
        print("[ERROR] Either --output or --verify must be specified.", file=sys.stderr)
        return 1
    if args.base_tsv is None:
        print("[ERROR] --base-tsv is required to compile.", file=sys.stderr)
        return 1

    stats = compile_akd_from_files(
        output_path=args.output,
        base_tsv=args.base_tsv,
        mwes=args.mwes,
        bigrams_tsvs=args.bigrams,
        provenance_tag=args.provenance_tag,
        block_size=args.block_size,
        recognition_tail=args.recognition_tail,
    )
    info = verify_akd(args.output)
    print(
        f"[AKD COMPILE OK] {args.output}: {stats['word_count']:,} words, "
        f"roman={stats['roman_key_count']:,}, skel={stats['skeleton_key_count']:,}, "
        f"mwe={stats['mwe_key_count']:,}, deva_skel={stats['deva_skeleton_key_count']:,}, "
        f"tail={stats['recognition_tail_words']:,} ({stats['recognition_tail_bytes']:,} B), "
        f"raw={stats['total_bytes']:,} B ({stats['total_bytes']/1024:.1f} KB), "
        f"gzip={stats['gzip_bytes']:,} B ({stats['gzip_bytes']/1024:.1f} KB), "
        f"crc32={info['payload_crc32']}"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
