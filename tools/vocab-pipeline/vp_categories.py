#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage 8: categories.

Marks what kind of token a word is when there is positive evidence for it: a name (place,
person, organisation, other) from name sources, a number or unit word, a bound marker, a
loanword by its shape, a word of another language. A word may carry several marks; the first of
``PRIORITY`` is its category.

Another language is marked only on positive evidence: the token is attested only in sources
written in that variety, or it is seen only in sentences identified as that language, or it
carries spelling or endings Nepali does not have (a nukta letter, Hindi plural and future
endings). A word that Nepali shares with Hindi, Sanskrit or Maithili is never marked for it.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path
from typing import Dict, FrozenSet, List, Optional, Sequence, Tuple

import vp_common as vc
import vp_normalize as vn

_DICT_PIPELINE = Path(__file__).resolve().parents[1] / "dict-pipeline"
if str(_DICT_PIPELINE) not in sys.path:
    sys.path.insert(0, str(_DICT_PIPELINE))

import audit_lexicon  # noqa: E402
import morphology as affix_morphology  # noqa: E402

PRIORITY = ("bound-marker", "number", "unit", "other-language", "proper-noun", "loanword")
COLUMNS = ("word", "category", "marks", "name_kinds", "language", "language_evidence")

# Occurrences in sentences of another language needed before context alone marks a word.
MIN_FOREIGN_CONTEXT = 3
# Form-based marks are dropped when Nepali sentences use the word this many times more often.
SHARED_RATIO = 10


def _norm(words: Sequence[str]) -> FrozenSet[str]:
    return frozenset(vn.normalize(w)[0] for w in words)


BOUND_MARKERS = _norm(affix_morphology.BOUND_MARKERS)
NUMBERS = _norm(audit_lexicon.basic_words()["numbers"]) - {"छ"}
UNITS = _norm("""मिटर किलोमिटर सेन्टिमिटर मिलिमिटर ग्राम किलोग्राम किलो मिलिग्राम लिटर मिलिलिटर टन क्विन्टल हेक्टर
    रोपनी आना पैसा दाम बिघा कट्ठा धुर तोला माना पाथी मुरी धार्नी इन्च फिट फुट माइल गज कोस डिग्री वाट किलोवाट मेगावाट
    भोल्ट प्रतिशत दर्जन सेकेन्ड मिनेट घण्टा घन्टा रुपैयाँ डलर""".split())
CLOSED_CLASS = _norm(
    audit_lexicon.basic_words()["pronoun_paradigm"] + audit_lexicon.basic_words()["particles_conjunctions_adverbs"]
    + audit_lexicon.basic_words()["postpositions"]
)

# Shapes that only loanwords have: the candra vowels, retroflex clusters with र, and consonant
# clusters that Sanskrit-derived and native words do not form. A heuristic, reported as such.
_LOAN_SHAPE = re.compile(
    "[\u0945\u0949\u090d\u0911]|ट्र|ड्र|फ्र|फ्ल|ब्ल|स्ट|क्ट|प्ट|फ्ट|ल्ट|र्ट|र्ड|ल्ड|क्स|िङ$"
)
_HINDI_FORM = ("nukta_letter", "hindi_function_word", "hindi_verb_ending", "hindi_plural_ending")


def loan_shape(word: str) -> bool:
    return _LOAN_SHAPE.search(word) is not None


def hindi_form(word: str) -> List[str]:
    return [i for i in audit_lexicon.foreign_indicators(word) if i in _HINDI_FORM]


def language_of(word: str, langs: str, ctx: Optional[Sequence[int]], lexical: int, names: int) -> Tuple[str, str]:
    """(language code, evidence) or ("", ""). ``ctx`` = (nepali, hindi, maithili, sanskrit) sentence counts."""
    if "ne" not in langs.split("+"):
        return langs, "attested only in sources written in " + langs
    nep, hin, mai, san = ctx if ctx else (0, 0, 0, 0)
    form = hindi_form(word)
    if form and not (nep >= SHARED_RATIO * max(1, hin) and nep >= SHARED_RATIO):
        return "hi", "form:" + "+".join(form)
    if lexical or names:
        return "", ""
    for code, n in (("hi", hin), ("mai", mai), ("sa", san)):
        if n >= MIN_FOREIGN_CONTEXT and nep == 0:
            return code, f"context: {n} sentences of that language, none Nepali"
    return "", ""


def categorise(word: str, n_names: int, name_kinds: str, n_lexical: int, langs: str, status: str, rule: str,
               listed: bool, ctx: Optional[Sequence[int]]) -> Tuple[str, List[str], str, str, str]:
    """(category, marks, name kinds, language, language evidence) of one word."""
    marks: List[str] = []
    if word in BOUND_MARKERS:
        marks.append("bound-marker")
    if word in NUMBERS:
        marks.append("number")
    if word in UNITS:
        marks.append("unit")
    lang, evidence = language_of(word, langs, ctx, n_lexical, n_names)
    if lang:
        marks.append("other-language")
    kinds = ""
    if n_names > 0:
        is_verb = rule.startswith("VERB") and status == "form-of-known-root"
        if not (listed or n_lexical > 0 or is_verb or word in CLOSED_CLASS or word in NUMBERS or word in BOUND_MARKERS):
            marks.append("proper-noun")
            kinds = name_kinds
        else:
            marks.append("name-element")
    if loan_shape(word):
        marks.append("loanword")
    category = next((p for p in PRIORITY if p in marks), "-")
    return category, marks, kinds or "-", lang or "-", evidence or "-"


def run_stage(run: vc.Run) -> Dict[str, object]:
    morph = vc.rows(run.work / "morph.tsv")
    context = vc.Side(run.work / "context.tsv")
    by_category: Dict[str, int] = {}
    by_mark: Dict[str, int] = {}
    by_name_kind: Dict[str, int] = {}
    by_language: Dict[str, int] = {}
    with vc.Writer(run.work / "categories.tsv") as out:
        for a in vc.rows(run.work / "attest.tsv"):
            m = next(morph)
            c = context.get(a[0])
            ctx = (int(c[6]), int(c[7]), int(c[8]), int(c[9])) if c else None
            category, marks, kinds, lang, evidence = categorise(
                a[0], int(a[13]), a[15], int(a[11]), a[16], m[3], m[2], m[4] == "1", ctx)
            if not marks:
                continue
            out.row((a[0], category, ",".join(marks), kinds, lang, evidence))
            by_category[category] = by_category.get(category, 0) + 1
            for k in marks:
                by_mark[k] = by_mark.get(k, 0) + 1
            if category == "proper-noun":
                by_name_kind[kinds] = by_name_kind.get(kinds, 0) + 1
            if lang != "-":
                by_language[lang] = by_language.get(lang, 0) + 1
    stats: Dict[str, object] = {
        "words_by_category": dict(sorted(by_category.items())), "words_by_mark": dict(sorted(by_mark.items())),
        "proper_nouns_by_kind": dict(sorted(by_name_kind.items())),
        "other_language_by_code": dict(sorted(by_language.items())),
        "closed_lists": {"bound_markers": len(BOUND_MARKERS), "numbers": len(NUMBERS), "units": len(UNITS)},
    }
    run.write_stats("categories", stats)
    return stats
