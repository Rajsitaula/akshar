#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Named, switchable text normalisation rules for the voice-typing benchmark.

Every rule that can change a score lives in this file. Changing what any rule does requires a new
``NORMALIZATION_VERSION``; ``test_voice_normalize.py`` pins a behaviour fingerprint so that a
silent change fails the tests, and the regression check refuses to compare different versions.
"""

from __future__ import annotations

import hashlib
import re
import unicodedata
from dataclasses import dataclass
from typing import Iterable, List, Optional, Sequence, Set, Tuple

NORMALIZATION_VERSION = "1.0.0"

ZERO_WIDTH = "\u200b\u200c\u200d\u2060\ufeff\u00ad"
DASHES = "-\u2010\u2011\u2012\u2013\u2014\u2015\u2212"
APOSTROPHES = "'\u2018\u2019\u02bc"
SPOKEN_SYMBOLS = "%\u2030&@#"
PUNCT_MARKS = ("।", ",", "?", "!")
MARK_ALIASES = {"॥": "।", "|": "।", "\uff1f": "?", "\uff01": "!", "\uff0c": ","}
_SENTINEL_BASE = 0xE000

_DIGITS = str.maketrans("०१२३४५६७८९", "0123456789")
_NUKTA = {0x0929: "\u0928\u093c", 0x0931: "\u0930\u093c", 0x0934: "\u0933\u093c"}
_DIGIT_COMMA = re.compile(r"(?<=\d),(?=\d{2,3}(?!\d))")
_NASALS = (("ङ", "कखगघ"), ("ञ", "चछजझ"), ("ण", "टठडढ"), ("न", "तथदध"), ("म", "पफबभ"))


@dataclass(frozen=True)
class Rule:
    name: str
    description: str
    justification: str


RULES: Tuple[Rule, ...] = (
    Rule("nfc", "Unicode Normalization Form C.",
         "Canonically equivalent code-point sequences are the same text. NFC also gives one "
         "form for the nukta letters U+0958 to U+095F (base letter plus U+093C)."),
    Rule("remove_zero_width", "Delete ZWJ, ZWNJ, ZWSP, word joiner, BOM and soft hyphen.",
         "These control glyph shaping, not sound. The Shrota vocabulary has no ZWJ or ZWNJ, so "
         "counting them measures the text layer only. Strict scores keep them."),
    Rule("nukta_form", "Write U+0929, U+0931 and U+0934 as base letter plus U+093C.",
         "Makes every nukta letter use the same two-code-point form. Nukta is never dropped."),
    Rule("unify_digits", "Devanagari digits become ASCII digits.",
         "The digit script is a keyboard setting, not a recognition result."),
    Rule("digit_grouping", "Delete a comma that groups digits (1,00,000 or 100,000).",
         "Grouping commas are typography. Decimal points and clock colons are kept."),
    Rule("hyphen_as_space", "Hyphens and dashes become a space (this rule splits words).",
         "Speech has no hyphen. A compound written joined is then counted as a word-boundary "
         "error, which is reported separately."),
    Rule("remove_punctuation",
         "Apostrophes between letters are deleted, and so is a closing bracket or quote between "
         "a letter and a Devanagari suffix ('(FTIR)मार्फत' is one word); '.' and ':' between "
         "digits are kept; % ‰ & @ # are kept; every other punctuation character and '|' "
         "becomes a space.",
         "Punctuation is scored on its own. A space, not deletion, so that 'हो,तर' stays two "
         "words; symbols that are read aloud are words."),
    Rule("lowercase_latin", "Lower-case letters that have case (Latin).",
         "Capitalisation is not spoken. Devanagari has no case."),
    Rule("fold_vowel_length", "Diagnosis only: ई→इ, ऊ→उ, ी→ि, ू→ु.",
         "Shows how much error is hrasva/dirgha spelling. These are real spelling errors."),
    Rule("fold_sibilants", "Diagnosis only: श and ष become स.",
         "Sibilants sound alike in speech. These are real spelling errors."),
    Rule("fold_ba_va", "Diagnosis only: व becomes ब.",
         "Ba and va sound alike in speech. These are real spelling errors."),
    Rule("fold_nasals", "Diagnosis only: homorganic nasal plus virama and ँ become ं.",
         "Shows how much error is nasal spelling (सङ्घ/संघ, आँ/आं)."),
    Rule("collapse_whitespace", "Runs of white space become one space; trim both ends.",
         "Spacing amount carries no meaning."),
)

RULE_NAMES: Tuple[str, ...] = tuple(rule.name for rule in RULES)
_LENIENT_ONLY = ("fold_vowel_length", "fold_sibilants", "fold_ba_va", "fold_nasals")
PROFILES = {
    "strict": ("nfc", "collapse_whitespace"),
    "normalized": tuple(n for n in RULE_NAMES if n not in _LENIENT_ONLY),
    "lenient_orthography": RULE_NAMES,
}
HEADLINE_PROFILES = ("strict", "normalized")


def _is_letter_or_mark(ch: str) -> bool:
    return ch != "" and unicodedata.category(ch)[0] in "LM"


def _closes_before_suffix(ch: str, prev: str, nxt: str) -> bool:
    closing = ch == '"' or unicodedata.category(ch) in ("Pe", "Pf")
    return closing and (_is_letter_or_mark(prev) or prev.isdigit()) and "\u0900" <= nxt <= "\u0963"


def _punctuation(text: str, rules: Set[str]) -> str:
    out: List[str] = []
    for i, ch in enumerate(text):
        prev = text[i - 1] if i else ""
        nxt = text[i + 1] if i + 1 < len(text) else ""
        if ch in DASHES:
            out.append(" " if "hyphen_as_space" in rules else ch)
        elif "remove_punctuation" not in rules:
            out.append(ch)
        elif ch in APOSTROPHES and _is_letter_or_mark(prev) and _is_letter_or_mark(nxt):
            continue
        elif _closes_before_suffix(ch, prev, nxt):
            continue
        elif ch in ".:" and prev.isdigit() and nxt.isdigit():
            out.append(ch)
        elif ch == "|" or (unicodedata.category(ch)[0] == "P" and ch not in SPOKEN_SYMBOLS):
            out.append(" ")
        else:
            out.append(ch)
    return "".join(out)


def apply_rules(text: str, rules: Iterable[str]) -> str:
    """Apply the named rules to ``text`` in the fixed order of ``RULES``."""
    active = set(rules)
    unknown = active - set(RULE_NAMES)
    if unknown:
        raise ValueError(f"unknown normalisation rules: {sorted(unknown)}")
    if "nfc" in active:
        text = unicodedata.normalize("NFC", text)
    if "remove_zero_width" in active:
        text = text.translate({ord(c): None for c in ZERO_WIDTH})
        if "nfc" in active:
            text = unicodedata.normalize("NFC", text)
    if "nukta_form" in active:
        text = text.translate(_NUKTA)
    if "unify_digits" in active:
        text = text.translate(_DIGITS)
    if "digit_grouping" in active:
        text = _DIGIT_COMMA.sub("", text)
    if "hyphen_as_space" in active or "remove_punctuation" in active:
        text = _punctuation(text, active)
    if "lowercase_latin" in active:
        text = text.lower()
    if "fold_vowel_length" in active:
        text = text.translate(str.maketrans("ईऊीू", "इउिु"))
    if "fold_sibilants" in active:
        text = text.translate(str.maketrans("शष", "सस"))
    if "fold_ba_va" in active:
        text = text.replace("व", "ब")
    if "fold_nasals" in active:
        for nasal, stops in _NASALS:
            text = re.sub(f"{nasal}\u094d(?=[{stops}])", "\u0902", text)
        text = text.replace("\u0901", "\u0902")
    if "collapse_whitespace" in active:
        text = " ".join(text.split())
    return text


def normalize(text: str, profile: str = "normalized") -> str:
    """Normalise ``text`` with one of the documented profiles."""
    return apply_rules(text, PROFILES[profile])


def words(text: str, profile: str = "normalized") -> List[str]:
    return normalize(text, profile).split()


def words_and_marks(text: str) -> Tuple[List[str], List[str], List[List[str]]]:
    """Split ``text`` into normalised words and the sentence punctuation that follows each.

    Returns ``(words, leading_marks, marks_after)``. The word list is the one the ``normalized``
    profile produces, so punctuation is aligned on exactly the words that WER is computed on.
    """
    text = unicodedata.normalize("NFC", text)
    for alias, mark in MARK_ALIASES.items():
        text = text.replace(alias, mark)
    # Protect digit-grouping commas before marks are replaced by placeholders.
    text = _DIGIT_COMMA.sub("", text)
    for index, mark in enumerate(PUNCT_MARKS):
        text = text.replace(mark, f" {chr(_SENTINEL_BASE + index)} ")
    out_words: List[str] = []
    leading: List[str] = []
    after: List[List[str]] = []
    for token in normalize(text, "normalized").split():
        index = ord(token[0]) - _SENTINEL_BASE if len(token) == 1 else -1
        if 0 <= index < len(PUNCT_MARKS):
            (after[-1] if after else leading).append(PUNCT_MARKS[index])
        else:
            out_words.append(token)
            after.append([])
    return out_words, leading, after


_PROBE: Sequence[str] = (
    "(FTIR)मार्फत “क”ले",
    "गर्‍यौँ गर्यौँ क\u200cख क़ ऩ न\u093c १,००,००० 3.5 10:30 २०२५", "हो,तर आमा-बुबा it's “WiFi” | ॥ । ?!",
    "५०% र & @ # $ ~ ½ (उदाहरण) डा.राम", "  सङ्घ   संघ आँ ई ऊ की कू शेष वन  ",
)


def fingerprint() -> str:
    """SHA-256 over the version and each profile's output on a fixed probe corpus."""
    digest = hashlib.sha256(NORMALIZATION_VERSION.encode())
    for profile, rules in sorted(PROFILES.items()):
        digest.update(f"{profile}:{','.join(rules)}".encode())
        for line in _PROBE:
            digest.update(apply_rules(line, rules).encode() + b"\n")
    return digest.hexdigest()


def rule_table(profile: Optional[str] = None) -> List[dict]:
    """Rules with the profiles that use them, for reports."""
    return [
        {
            "name": rule.name,
            "description": rule.description,
            "justification": rule.justification,
            "profiles": [p for p, names in PROFILES.items() if rule.name in names],
        }
        for rule in RULES
        if profile is None or rule.name in PROFILES[profile]
    ]
