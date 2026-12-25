#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""The tier of a validated word: the rules of the dictionary build, given this pipeline's facts.

There is one tier rule in the project, ``tools/dict-pipeline/tiers.py``. This module decides
nothing. It says which fact of this pipeline fills which field of ``tiers.WordFacts`` and calls
``tiers.assign_tier``, ``tiers.is_common_root`` and ``tiers.form_of_common_entry`` in the order the
dictionary build calls them.

What this pipeline passes:

    sources         ``corpus`` when running text of the scope shows the word. ``open-word-list`` when
                    the project's open list or a list compiled by people holds it, and also when
                    no text of the scope shows it: every word that reaches this rule is a
                    validated word of this vocabulary, so a word without a count is one the
                    vocabulary lists on other evidence (a source that carries no counts, or text
                    outside the scope). The rule's test "neither lexical nor corpus evidence"
                    asks whether anything vouches for the word, and the validity property has
                    answered that. Such a word is a lexeme without corpus evidence: RARE with
                    the EXTENDED bit, or a form of an entry in common use. A name without a
                    count stays a name
    count, groups   occurrences, and independent text origins that show the word
    per_million     the larger of the pooled and the register-balanced rate (``vp_frequency``),
                    0 for a word that no text shows
    starter_word    a word of the engine's starter word lists (not of its pair lists)
    is_bound_marker, strong_name   from the category stage
    engine_root     the stem the engine reads the word as a regular form of. Every form reading of
                    this pipeline is the engine's, so it fills ``engine_root`` and never
                    ``analysis_root``: a form is INFLECTED when its root is in common use (rule 8)
                    and is otherwise judged like any other word, by its own rate
    engine_variant  the engine reads it as an accepted variant spelling of the form

What it does not pass: ``thin_admission`` (the build's word for a corpus word it admitted on a
small count; here a word is admitted by a named evidence route and the validity band says how
strong that is) and the fields about misspellings, bare stems and glued forms (such words are not
in the production list; the spelling level keeps them out before a tier is asked for).

Validity band and spelling level are not inputs. They are properties of their own, written beside
the tier. A feature that wants to hold back a doubted spelling reads the spelling level;
``strict`` is the tier such a feature would store.

Two scopes of evidence give two tiers. ``all`` counts every source. ``cleared`` counts the sources
whose bulk terms are cleared, for a build that may ship only statistics derived from those.
"""

from __future__ import annotations

import sys
from pathlib import Path
from typing import FrozenSet, Tuple

import vp_common as vc
import vp_normalize as vn

_DICT_PIPELINE = Path(__file__).resolve().parents[1] / "dict-pipeline"
if str(_DICT_PIPELINE) not in sys.path:
    sys.path.insert(0, str(_DICT_PIPELINE))

import nepali_lexicon  # noqa: E402
import tiers  # noqa: E402

SCOPES = ("all", "cleared")
ENGINE_LISTS_DIR = (
    vc.repo_root() / "core" / "nepali-linguistics" / "src" / "commonMain" / "kotlin" / "org" / "akshar" / "linguistics"
)
OFFERED = (tiers.TIER_COMMON, tiers.TIER_INFLECTED, tiers.TIER_PROPER_NOUN)
OFFERED_NAMES = tuple(tiers.TIER_NAMES[t] for t in OFFERED)

Decision = Tuple[int, str]


def starter_words(directory: Path = ENGINE_LISTS_DIR) -> FrozenSet[str]:
    """The words of the engine's starter word lists, normalized like every other token.

    A word that only the lists of word pairs and triples hold is not a starter word, as in the
    dictionary build (``nepali_lexicon.KOTLIN_PAIR_LISTS``).
    """
    if not directory.is_dir():
        return frozenset()
    found = nepali_lexicon.read_kotlin_word_lists(directory)
    return frozenset(
        vn.normalize(word)[0] for word, lists in found.items()
        if any(name not in nepali_lexicon.KOTLIN_PAIR_LISTS for name in lists)
    )


def facts(word: str, *, listed: bool, count: int, groups: int, per_million: float, bound_marker: bool,
          strong_name: bool, engine_root: str, engine_variant: bool, starter: bool) -> tiers.WordFacts:
    sources = set()
    if listed or (count <= 0 and not strong_name):
        sources.add("open-word-list")
    if count > 0:
        sources.add("corpus")
    return tiers.WordFacts(
        word=word, sources=frozenset(sources), count=count, groups=groups,
        is_bound_marker=bound_marker, strong_name=strong_name,
        per_million=per_million if count > 0 else 0.0, starter_word=starter,
        engine_root=engine_root if engine_root not in ("", "-", word) else "",
        engine_variant=engine_variant,
    )


def first(f: tiers.WordFacts) -> Decision:
    """Rules 1 to 7: the word judged by its own evidence."""
    return tiers.assign_tier(f)


def is_common_root(own: Decision, f: tiers.WordFacts) -> bool:
    """Whether forms of this word are forms of an entry in common use."""
    return tiers.is_common_root(own, f)


def final(own: Decision, f: tiers.WordFacts, root_is_common: bool) -> Decision:
    """Rule 8: a regular form of an entry in common use is INFLECTED when its own evidence is little."""
    return tiers.form_of_common_entry(own, f, root_is_common)


def low_bits(decision: Decision, f: tiers.WordFacts, secondary_variant: bool) -> int:
    """The low bits this pipeline knows: an accepted variant spelling is offered after the standard one."""
    if secondary_variant or (decision[1] == tiers.FORM_OF_COMMON_RULE and f.engine_variant):
        return tiers.FLAG_SECONDARY_VARIANT
    return 0


def strict(tier: int) -> int:
    """The tier a build stores for a doubted spelling when it wants such a word recognized and never
    offered. A bound marker is a closed class and stays what it is."""
    return tier if tier == tiers.TIER_BOUND_MARKER else tiers.TIER_UNVERIFIED


def name(tier: int) -> str:
    return tiers.TIER_NAMES[tier]


def flags(tier: int, bits: int, count: int) -> int:
    return tiers.pack_flags(tier, bits, count)
