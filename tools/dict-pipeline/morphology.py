#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Affix grammar of the Nepali lexicon build: generation, analysis and the corrections to ne_NP.aff.

The pinned Hunspell affix file is used as it is published. Three of its rules produce forms that
the grammar reference (``docs/skills/nepali-byakaran``) does not accept; they are corrected here as
rules over the generated form, with the old form recorded so that it can be listed or aliased:

``pronoun-oblique``  A case marker goes on the oblique stem of यो, त्यो, को, जो and ऊ (यसबाट,
                     जसलाई), not on the nominative (योबाट, जोलाई). With the comitative endings
                     (सँग, सँगै, सित) both stems are generated: the reference itself gives ऊसँग
                     beside उससँग, and the corpora show the nominative with these endings for
                     the whole class (कोसँग, जोसँग, योसँगै). Such pairs are listed for a linguist.
``aspect-auxiliary`` The auxiliary of the imperfect aspect is written apart (जाँदै छ, पढ्दै
                     थिइन्: reference, spelling section on what is written apart). A participle
                     in -दै with an auxiliary of ``ASPECT_AUXILIARIES`` joined to it is one glued
                     form (``split_glued_auxiliary``).
``unknown-past-2sg`` The second person low-grade unknown past is -एछस् (पढेछस्), feminine
                     -इछेस् (पढिछेस्); the affix file gives -इछस्.
``eyelash``          Handled by ``orthography_repairs`` for every verb form.

Python standard library only.
"""

from __future__ import annotations

import re
from typing import Dict, Iterable, Iterator, List, NamedTuple, Optional, Sequence, Set, Tuple

HALANTA = "\u094d"
PLURAL = "हरू"
# Case markers and postpositions that the grammar reference writes joined to their noun
# (SKILL.md section 9 and its word-boundary table). Each can also follow the plural marker.
CASE_MARKERS: Tuple[str, ...] = (
    "को", "का", "की", "मा", "ले", "लाई", "बाट", "देखि", "द्वारा", "सँग", "सम्म", "तिर", "भन्दा",
)
# Further joined endings found in ne_NP.aff (flags 15, 16, 18, 19).
AFFIX_FILE_MARKERS: Tuple[str, ...] = ("सँगै", "सित")
# The closed class that never stands as a word of its own: tier BOUND_MARKER.
BOUND_MARKERS: Tuple[str, ...] = CASE_MARKERS + (PLURAL,)
VERB_FLAGS: Tuple[str, ...] = ("1", "8", "9", "10", "11", "12")
NOMINAL_FLAGS: Tuple[str, ...] = ("13", "15", "16", "18", "19")

# Nominative pronoun -> oblique stem (SKILL.md section 8, pronoun table).
PRONOUN_OBLIQUE: Dict[str, str] = {"यो": "यस", "त्यो": "त्यस", "को": "कस", "जो": "जस", "ऊ": "उस"}
# Endings with which the nominative stem is in use beside the oblique one (see module text).
NOMINATIVE_ALSO_VALID_ENDINGS: Tuple[str, ...] = ("सँग", "सँगै", "सित")
# Finite forms of the auxiliary that follow an aspect participle (reference: verb tables of the
# imperfect and perfect aspect, and the persons of छ and थियो). A closed class.
ASPECT_AUXILIARIES: Tuple[str, ...] = (
    "छु", "छौँ", "छौं", "छस्", "छेस्", "छौ", "छ", "छे", "छन्", "छिन्",
    "थिएँ", "थियौँ", "थियौं", "थिइस्", "थियौ", "थियो", "थिई", "थिए", "थिइन्", "हुनेछ",
)
IMPERFECT_PARTICIPLE_ENDING = "दै"

_ALL_MARKERS: Tuple[str, ...] = tuple(sorted(set(CASE_MARKERS + AFFIX_FILE_MARKERS), key=lambda m: (-len(m), m)))
NOMINAL_SUFFIXES: Tuple[str, ...] = tuple(
    sorted(set(_ALL_MARKERS) | {PLURAL} | {PLURAL + m for m in _ALL_MARKERS}, key=lambda m: (-len(m), m))
)
_NOMINATIVE_OF: Dict[str, List[str]] = {}
for _nominative, _oblique in sorted(PRONOUN_OBLIQUE.items()):
    _NOMINATIVE_OF.setdefault(_oblique, []).append(_nominative)
_UNKNOWN_PAST_2SG = (("िछस्", "ेछस्", "िछेस्"), ("इछस्", "एछस्", "इछेस्"))


class Generated(NamedTuple):
    form: str
    root: str
    flag: str
    strip: str
    add: str
    correction: str = ""   # name of the correction that produced this form, or ""
    replaced: str = ""     # the form the uncorrected rule would have produced


def is_case_ending(add: str) -> bool:
    return add in NOMINAL_SUFFIXES


def split_nominal(word: str) -> Optional[Tuple[str, str]]:
    """Splits ``word`` into (base, suffix) for the longest joined nominal ending, or None."""
    for suffix in NOMINAL_SUFFIXES:
        if len(word) > len(suffix) + 1 and word.endswith(suffix):
            return word[: -len(suffix)], suffix
    return None


def split_glued_auxiliary(word: str) -> Optional[Tuple[str, str]]:
    """(participle in -दै, auxiliary) when ``word`` is the two written as one, else None."""
    for auxiliary in sorted(ASPECT_AUXILIARIES, key=lambda a: (-len(a), a)):
        if len(word) > len(auxiliary) and word.endswith(auxiliary):
            head = word[: -len(auxiliary)]
            if head.endswith(IMPERFECT_PARTICIPLE_ENDING) and len(head) > len(IMPERFECT_PARTICIPLE_ENDING):
                return head, auxiliary
    return None


def correct_unknown_past(form: str) -> Optional[Tuple[str, str]]:
    """For a verb form ending in -इछस्: the masculine and the feminine form of the reference."""
    for wrong, masculine, feminine in _UNKNOWN_PAST_2SG:
        if form.endswith(wrong):
            stem = form[: -len(wrong)]
            return stem + masculine, stem + feminine
    return None


class AffixGrammar:
    """Roots with their flags and the suffix rules of the affix file."""

    def __init__(self, roots: Dict[str, Set[str]], sfx_rules: Dict[str, List[Tuple[str, str, str]]]) -> None:
        self.roots = roots
        self.sfx_rules = sfx_rules
        self._conds: Dict[str, "re.Pattern[str]"] = {}
        self._reverse: Dict[str, List[Tuple[str, str, str, str]]] = {}
        self._max_add = 0
        for flag, rules in sfx_rules.items():
            for strip, add, cond in rules:
                adds = [add]
                if flag in VERB_FLAGS:
                    fixed = correct_unknown_past(add)
                    if fixed:
                        adds = list(fixed)
                for a in adds:
                    if a:
                        self._reverse.setdefault(a, []).append((flag, strip, add, cond))
                        self._max_add = max(self._max_add, len(a))

    def flags_of(self, root: str) -> Set[str]:
        return self.roots.get(root, set())

    def is_verb_root(self, root: str) -> bool:
        flags = self.roots.get(root)
        return bool(flags) and any(f in flags for f in VERB_FLAGS)

    def _matches(self, root: str, cond: str) -> bool:
        if cond == ".":
            return True
        pattern = self._conds.get(cond)
        if pattern is None:
            pattern = re.compile(cond + "$")
            self._conds[cond] = pattern
        return pattern.search(root) is not None

    def apply(self, root: str, flag: str, strip: str, add: str, cond: str) -> List[Generated]:
        """The forms one rule gives for one root, after the corrections of this module."""
        if not self._matches(root, cond) or (strip and not root.endswith(strip)):
            return []
        stem = root[: -len(strip)] if strip else root
        plain = stem + add
        if root in PRONOUN_OBLIQUE and is_case_ending(add):
            oblique = PRONOUN_OBLIQUE[root] + add
            out = [Generated(oblique, root, flag, strip, add, "pronoun-oblique", plain)]
            if any(add == e or add == PLURAL + e for e in NOMINATIVE_ALSO_VALID_ENDINGS):
                return [Generated(oblique, root, flag, strip, add, "pronoun-oblique"), Generated(plain, root, flag, strip, add)]
            return out
        if flag in VERB_FLAGS:
            fixed = correct_unknown_past(plain)
            if fixed:
                return [Generated(f, root, flag, strip, add, "unknown-past-2sg", plain) for f in fixed]
        return [Generated(plain, root, flag, strip, add)]

    def expand(self, root: str, flags: Optional[Iterable[str]] = None) -> Iterator[Generated]:
        """Every form of ``root`` under its flags (or the given ones), in rule order."""
        own = self.roots.get(root, set())
        for flag in sorted(own if flags is None else [f for f in flags if f in own], key=int):
            for strip, add, cond in self.sfx_rules.get(flag, ()):
                yield from self.apply(root, flag, strip, add, cond)

    def analyse(self, word: str) -> List[Generated]:
        """Every (root, rule) of the grammar that generates ``word``."""
        found: List[Generated] = []
        for size in range(1, min(self._max_add, len(word)) + 1):
            for flag, strip, add, cond in self._reverse.get(word[-size:], ()):
                stem = word[:-size] + strip
                # An oblique pronoun stem stands for its nominative root (यस for यो).
                for root in [stem] + _NOMINATIVE_OF.get(stem, []):
                    if flag not in self.roots.get(root, ()):
                        continue
                    for generated in self.apply(root, flag, strip, add, cond):
                        if generated.form == word:
                            found.append(generated)
        return found


def load_affix_grammar(dic_lines: Sequence[str], sfx_rules: Dict[str, List[Tuple[str, str, str]]], normalize, is_valid) -> Tuple[AffixGrammar, Dict[str, int]]:
    """Builds the grammar from the lines of ``ne_NP.dic`` (first line is the entry count)."""
    roots: Dict[str, Set[str]] = {}
    raw = 0
    rejected = 0
    for raw_line in dic_lines[1:]:
        s = raw_line.replace("\ufeff", "").strip()
        if not s:
            continue
        raw += 1
        token = s.split()[0]
        if "/" in token:
            raw_root, raw_flags = token.split("/", 1)
            flags = [fl.strip() for fl in raw_flags.split(",") if fl.strip()]
        else:
            raw_root, flags = token, []
        word = normalize(raw_root)
        if not is_valid(word):
            rejected += 1
            continue
        roots.setdefault(word, set()).update(flags)
    return AffixGrammar(roots, sfx_rules), {"raw_dic_entries": raw, "rejected_dic_entries": rejected}
