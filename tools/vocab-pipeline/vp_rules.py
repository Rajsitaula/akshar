#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage 7: rules of the grammar skill as functions.

Each rule answers for one word: ``P`` passes, ``V`` violates, ``N`` not applicable. Next to each
rule stands the section of ``docs/skills/nepali-byakaran`` it encodes. Only rules that can be
stated without exceptions on the form of the word alone are here; ``NOT_ENCODED`` lists the
others with the reason. The skill itself warns that a rule shows a possibility and that the
established form of a word ranks above it, so a ``V`` is evidence about spelling, and what
follows from it is decided in ``vp_variants`` and ``vp_properties``.
"""

from __future__ import annotations

import re
from typing import Callable, Dict, List, NamedTuple, Optional, Tuple

import vp_common as vc
import vp_morph as vm

PASS, VIOLATES, NOT_APPLICABLE = "P", "V", "N"

VIRAMA = "\u094d"

# Case markers and postpositions written joined (SKILL.md section 12, varnavinyas.md section 5).
CASE_ENDINGS = (
    "को", "का", "की", "ले", "लाई", "मा", "बाट", "सँग", "सित", "देखि", "सम्म", "तिर", "द्वारा", "प्रति", "भन्दा",
    "भित्र", "बीच", "माथि", "मुनि", "समेत", "सहित", "बारे", "पनि", "नै", "मै", "कै", "लेनै",
)
_CASE = "(?:" + "|".join(sorted(CASE_ENDINGS, key=len, reverse=True)) + ")"


class Rule(NamedTuple):
    id: str
    cite: str            # section of the grammar skill
    statement: str
    fn: Callable[[str, str, str], str]   # (word, morph rule-id, morph status) -> P / V / N


# ---------------------------------------------------------------------------------------------
# R1: the plural marker is हरू
# ---------------------------------------------------------------------------------------------

_PLURAL = re.compile(f"^(.{{2,}}?)(हरु|हरू)({_CASE}{{0,2}})$")
# Words that end in these letters without being a plural.
_NOT_PLURAL = frozenset("हरु हरू".split())


def plural_haru(word: str, rule: str = "", status: str = "") -> str:
    """The plural marker is written हरू with a long vowel, alone or before a case marker."""
    m = _PLURAL.match(word)
    if not m or word in _NOT_PLURAL:
        return NOT_APPLICABLE
    return PASS if m.group(2) == "हरू" else VIOLATES


def plural_standard(word: str, rule: str = "") -> Optional[str]:
    """The standard spelling of a word written with the short-u plural marker, else None.

    ``rule`` is the engine's rule-id: the engine also reads the marker in words this rule's pattern
    does not take (the marker by itself, a marker after a short stem)."""
    if word == "हरु":
        return "हरू"
    m = _PLURAL.match(word)
    if m and word not in _NOT_PLURAL:
        return m.group(1) + "हरू" + m.group(3) if m.group(2) == "हरु" else None
    if vm.spelling_flag(rule) == "MISSPELT" and ":" in rule:
        suffixes = rule.rsplit("@", 1)[0].split(":", 1)[1].split("+")
        tail = "".join(suffixes)
        if "हरु" in suffixes and tail and word.endswith(tail):
            at = len(word) - len(tail) + len("".join(suffixes[:suffixes.index("हरु")]))
            return word[:at] + "हरू" + word[at + len("हरु"):]
    return None


class Ruling(NamedTuple):
    """A decision of the owner about a rule: what it says, when and where it was given."""

    rule: str            # id of the rule of ``RULES`` it is about
    date: str
    source: str
    statement: str
    effect: str


# Rulings change what follows from a violation; the rule itself still says which spelling is the
# standard one. They are read by the revised spelling step of ``vp_properties``; the spelling level
# of the first reading (column ``spelling``) is the one of the runs before the ruling.
RULINGS: Tuple[Ruling, ...] = (
    Ruling("plural-haru", "2026-12-25", "owner ruling 2026-12-25",
           "Prefer हरू in standard Nepali suggestions. Recognize हरु as a commonly used alternative during ordinary "
           "typing. Do not automatically replace it. Explicit grammar and spelling correction may recommend the "
           "standard form.",
           "a word written with the short-u plural marker is an accepted alternative of the same word with the "
           "long-u marker, which is recorded as its standard form; it is never a mistake, and its alias row is "
           "not a correction"),
)
RULING_BY_RULE = {r.rule: r for r in RULINGS}


# ---------------------------------------------------------------------------------------------
# R2: a class nasal stands before a stop of its own class
# ---------------------------------------------------------------------------------------------

_VARGA: Dict[str, str] = {}
for _nasal, _stops in (("ङ", "कखगघ"), ("ञ", "चछजझ"), ("ण", "टठडढ"), ("न", "तथदध"), ("म", "पफबभ")):
    for _c in _stops:
        _VARGA[_c] = _nasal
_CLASS_NASAL = re.compile(f"([ङञण]){VIRAMA}([कखगघचछजझटठडढतथदधपफबभ])")


def nasal_class(word: str, rule: str = "", status: str = "") -> str:
    """ङ्, ञ् and ण् are written only before a stop of their own class (अङ्क, पञ्च, घण्टा)."""
    found = _CLASS_NASAL.findall(word)
    if not found:
        return NOT_APPLICABLE
    return PASS if all(_VARGA[stop] == nasal for nasal, stop in found) else VIOLATES


# ---------------------------------------------------------------------------------------------
# R3: tatsama words the skill lists with a final halanta
# ---------------------------------------------------------------------------------------------

HALANTA_WORDS = ("महान्", "श्रीमान्", "जगत्", "अर्थात्", "अकस्मात्", "परिषद्", "मन्त्रिपरिषद्", "संसद्", "विद्युत्", "धनवान्")
_HALANTA_BARE = {w[:-1]: w for w in HALANTA_WORDS}
_HALANTA = re.compile("^(" + "|".join(sorted(_HALANTA_BARE, key=len, reverse=True)) + f")({VIRAMA}?)((?:हरू)?{_CASE}{{0,2}})$")


def halanta_listed(word: str, rule: str = "", status: str = "") -> str:
    """महान्, श्रीमान्, जगत्, अर्थात्, अकस्मात्, परिषद्, संसद्, विद्युत्, धनवान् keep their halanta, also before a marker."""
    m = _HALANTA.match(word)
    if not m:
        return NOT_APPLICABLE
    return PASS if m.group(2) else VIOLATES


def halanta_preferred(word: str) -> Optional[str]:
    """The spelling with the halanta of a word that ``halanta_listed`` marks as violating."""
    m = _HALANTA.match(word)
    if not m or m.group(2):
        return None
    return m.group(1) + VIRAMA + m.group(3)


# ---------------------------------------------------------------------------------------------
# R4: the nasal sign of a verb in आउ/इउ sits on the उ
# ---------------------------------------------------------------------------------------------

_NASAL_MOVED = re.compile("[ाि]ँउ(?=[दछथ])")
_NASAL_PLACED = re.compile("[ाि]उँ(?=[दछथ])")


def candrabindu_place(word: str, rule: str = "", status: str = "") -> str:
    """In आउँछ, पाउँदा, पिउँदै the candrabindu is on the उ, not on the vowel before it (पाँउदा)."""
    if _NASAL_MOVED.search(word):
        return VIOLATES
    return PASS if _NASAL_PLACED.search(word) else NOT_APPLICABLE


# ---------------------------------------------------------------------------------------------
# R5 and R6: what the morphology engine says about a form of a known root
# ---------------------------------------------------------------------------------------------


def paradigm_spelling(word: str, rule: str = "", status: str = "") -> str:
    """A form of a listed root is spelled as the paradigm has it (गर्‍यो, घरहरू, गर्छौँ), not गर्यो, घरहरु."""
    flag = vm.spelling_flag(rule)
    if flag == "MISSPELT":
        return VIOLATES
    if flag in ("STANDARD", "VARIANT") and status == "form-of-known-root":
        return PASS
    return NOT_APPLICABLE


def written_apart(word: str, rule: str = "", status: str = "") -> str:
    """The auxiliary after दै or एको and a particle are written apart (जाँदै छ, घर नै), not as one word."""
    return VIOLATES if vm.spelling_flag(rule) == "JOINED" else NOT_APPLICABLE


RULES: Tuple[Rule, ...] = (
    Rule("plural-haru", "SKILL.md section 6 (table: विद्यार्थी + हरू + लाई) and section 8 (वचन): the skill writes the marker "
         "as हरू in every example and does not state the rule in words; the engine's paradigm marks हरु as a mistake",
         "the plural marker is हरू, never हरु", plural_haru),
    Rule("nasal-class", "SKILL.md section 5 (वर्गीय नासिक्य table); varnavinyas.md section 2 item 1",
         "ङ्, ञ्, ण् only before a stop of their own class", nasal_class),
    Rule("halanta-listed", "varnavinyas.md section 4 (तत्सम अन्त्य row); SKILL.md section 5 (अन्त्यको हलन्त)",
         "the listed tatsama words keep their final halanta", halanta_listed),
    Rule("candrabindu-place", "SKILL.md section 5 (पाँउदा, पाउँदा); varnavinyas.md section 2 (क्रियापदमा चन्द्रबिन्दु)",
         "the nasal sign of आउ/इउ stems is on the उ", candrabindu_place),
    Rule("paradigm-spelling", "kriya-vakya.md sections 1 and 2; varnavinyas.md sections 1 ga, 2 (क्रियापद), 4; SKILL.md sections 8 to 11",
         "a form of a listed root follows the paradigm (engine: MISSPELT)", paradigm_spelling),
    Rule("written-apart", "varnavinyas.md section 5 (छुट्याउने); SKILL.md section 12",
         "auxiliaries and particles are separate words (engine: JOINED)", written_apart),
)
RULE_IDS = tuple(r.id for r in RULES)

# Rules of the skill that are not encoded, and why. Reported, never applied.
NOT_ENCODED: Tuple[Tuple[str, str, str], ...] = (
    ("vowel length by word class", "varnavinyas.md section 1 kha",
     "needs the word class and the origin (tatsama, tadbhava, loan), which the form does not show; the skill lists exceptions (सम्धी, साथी, चाहिँ)"),
    ("vowel length in tatsama words", "varnavinyas.md section 1 ka; SKILL.md section 4",
     "needs the Sanskrit original; sandhi lengthens vowels the prefix rule would shorten (अभीष्ट, प्रतीक्षा)"),
    ("noun and imperative of one root", "varnavinyas.md section 1 gha",
     "जित/जीत, कुद/कूद are both words; which one is meant depends on the sentence"),
    ("anusvara before य र ल व श ष स ह", "varnavinyas.md section 2 item 2; SKILL.md section 5",
     "true of the prefix सम् only; अन्य, पुण्य, साम्य, नम्र, अम्ल keep the nasal consonant"),
    ("candrabindu in tadbhava and loan words", "varnavinyas.md section 2 item 3",
     "needs the origin of the word"),
    ("श, ष, स by position", "varnavinyas.md section 3",
     "the table gives strong signals, not rules; loans and names keep their own letter (शहर/सहर, शेर्पा)"),
    ("ब and व", "varnavinyas.md section 3",
     "decided by pronunciation and origin; both letters occur in every position"),
    ("ऋ only in tatsama, क्ष and ज्ञ mostly tatsama", "varnavinyas.md section 3 (अन्य)",
     "needs the origin; names are exceptions (क्षेत्री)"),
    ("final halanta of verb forms without a listed root", "varnavinyas.md section 4",
     "गर्छन्/गर्छन is decided by the paradigm when the root is known; for an unknown root the bare form can be another word"),
    ("short final vowel of postpositions and particles", "varnavinyas.md section 1 kha (नामयोगी, संयोजक, निपात)",
     "लागी, देखी, फेरी are also forms or words of their own (देखादेखी, फेरी in section 9); the form alone does not decide"),
    ("two postpositions written apart", "varnavinyas.md section 5 (छुट्याउने)",
     "the engine knows which pairs are written joined; outside its lexicon a second marker cannot be told from part of a root"),
    ("confusable pairs", "varnavinyas.md section 9",
     "both members are words; they are kept apart and never aliased"),
)


def results(word: str, rule: str = "", status: str = "") -> List[Tuple[str, str]]:
    """(rule id, P or V) for every rule that applies to the word."""
    out: List[Tuple[str, str]] = []
    for r in RULES:
        verdict = r.fn(word, rule, status)
        if verdict != NOT_APPLICABLE:
            out.append((r.id, verdict))
    return out


def encode(res: List[Tuple[str, str]]) -> str:
    return ";".join(f"{rid}:{v}" for rid, v in res) or "-"


def decode(text: str) -> Dict[str, str]:
    if not text or text == "-":
        return {}
    return dict(item.split(":", 1) for item in text.split(";"))


def run_stage(run: vc.Run) -> Dict[str, object]:
    """Writes ``rules.tsv`` (word, results) for the words to which at least one rule applies."""
    counts: Dict[str, Dict[str, int]] = {r.id: {"P": 0, "V": 0} for r in RULES}
    words = applied = 0
    with vc.Writer(run.work / "rules.tsv") as out:
        for m in vc.rows(run.work / "morph.tsv"):
            words += 1
            res = results(m[0], m[2], m[3])
            if res:
                applied += 1
                out.row((m[0], encode(res)))
                for rid, v in res:
                    counts[rid][v] += 1
    stats: Dict[str, object] = {
        "words": words, "words_with_a_rule_result": applied, "by_rule": counts,
        "rules": [{"id": r.id, "cite": r.cite, "statement": r.statement} for r in RULES],
        "rulings": [r._asdict() for r in RULINGS],
        "not_encoded": [{"rule": a, "cite": b, "why": c} for a, b, c in NOT_ENCODED],
    }
    run.write_stats("rules", stats)
    return stats
