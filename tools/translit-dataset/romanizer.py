#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Unicode Nepali to the Roman people type on phones (section 2).

A *persona* is one consistent way of typing: somebody who writes ``x`` for छ does so throughout a
message. Variants therefore come from a list of personas, not from random permutations of letters.

Slips of the finger are made by :func:`make_typo` alone and always carry ``isIntentionalTypo=True``.

Text may carry its own Roman form where spelling alone cannot decide it: ``खान{khana}``.
"""

from __future__ import annotations

import random
import re
from dataclasses import dataclass
from typing import Dict, FrozenSet, List, NamedTuple, Optional, Sequence, Tuple

from schema import RomanVariant, normalize_roman, roman_dedup_key

HALANTA = "\u094d"
JOINERS = "\u200c\u200d"

# Consonant -> (plain, digraph for the aspirated or special sound)
CONSONANTS = {
    "क": "k", "ख": "kh", "ग": "g", "घ": "gh", "ङ": "ng", "च": "ch", "छ": "chh", "ज": "j", "झ": "jh",
    "ञ": "n", "ट": "t", "ठ": "th", "ड": "d", "ढ": "dh", "ण": "n", "त": "t", "थ": "th", "द": "d",
    "ध": "dh", "न": "n", "प": "p", "फ": "ph", "ब": "b", "भ": "bh", "म": "m", "य": "y", "र": "r",
    "ल": "l", "व": "w", "श": "sh", "ष": "sh", "स": "s", "ह": "h",
}
VOWEL_LETTERS = {
    "अ": "a", "आ": "aa", "इ": "i", "ई": "ii", "उ": "u", "ऊ": "uu", "ऋ": "ri", "ए": "e", "ऐ": "ai",
    "ओ": "o", "औ": "au", "ऑ": "o", "ऍ": "e",
}
MATRAS = {
    "ा": "aa", "ि": "i", "ी": "ii", "ु": "u", "ू": "uu", "ृ": "ri", "े": "e", "ै": "ai", "ो": "o",
    "ौ": "au", "ॉ": "o", "ॅ": "e",
}

# A final inherent vowel that is spoken although spelling rules would drop it.
KEEP_FINAL = frozenset("र म न त छ व तर तिर भन गर बस हेर नगर नभन जान खान हुन लिन धुन छुन रुन नजान नखान नहुन".split())
# ... and by form: गरेर garera, घरबाट gharbata, बनाउन banauna.
_KEEP_FINAL_RE = re.compile(r"(?:[एे]र|.बाट|[ािआइ]उन|पिउन|.छ|[ैेए]न|.तिर|सँग)$")
_NOT_CONJUNCTIVE = frozenset("शेर कुबेर सबेर अबेर फेर हेरफेर मुटुफेर बेर एकेर अन्धेर".split())

# Endings that start a new syllable group: the vowel before them is dropped (घरमा gharma).
SUFFIX_STARTS = (
    "को", "का", "की", "मा", "ले", "लाई", "बाट", "सँग", "हरू", "सम्म", "देखि", "भन्दा", "भित्र", "पछि",
    "ता", "पन", "तिर", "दार", "वाला", "मै", "कै", "लै", "नै",
)

# Whole words whose usual typing no rule gives. First form: everyday; then shorter or older habits.
WORD_FORMS: Dict[str, Dict[str, str]] = {
    "तपाईं": {"base": "tapai", "long": "tapaai", "nasal": "tapain"},
    "तपाईँ": {"base": "tapai", "long": "tapaai", "nasal": "tapain"},
    "आज": {"noaa": "aja", "base": "aaja"},
    "बाट": {"base": "bata"},
    "यार": {"sms": "yar", "base": "yaar"},
    "मलाई": {"base": "malai", "long": "malaai", "sms": "mlai"},
    "के": {"base": "ke", "sms": "k"},
    "छ": {"chh": "chha", "ch": "cha", "x": "xa"},
    "हजुर": {"base": "hajur", "sms": "hjr"},
    "धेरै": {"base": "dherai"},
    "काठमाडौँ": {"base": "kathmandu", "sms": "ktm"},
    "काठमाडौं": {"base": "kathmandu", "sms": "ktm"},
    "पोखरा": {"base": "pokhara"},
    "चितवन": {"base": "chitwan"},
    "नेपाल": {"base": "nepal"},
    "नेपाली": {"base": "nepali"},
    "विराटनगर": {"base": "biratnagar"},
    "वीरगन्ज": {"base": "birgunj"},
    "दशैँ": {"base": "dashain", "s": "dasain"},
    "तिमी": {"base": "timi", "sms": "tmi"},
    "तिम्रो": {"base": "timro", "sms": "tmro"},
    "राम्रो": {"base": "ramro", "long": "raamro"},
    "अनि": {"base": "ani"},
    "किनभने": {"base": "kinabhane", "v": "kinavane"},
    "मात्र": {"base": "matra"},
    "वर्ष": {"base": "barsha", "s": "barsa"},
    "विद्यालय": {"base": "bidyalaya", "w": "vidyalaya"},
    "कार्यालय": {"base": "karyalaya"},
    "प्रिय": {"base": "priya"},
    "समय": {"base": "samaya", "short": "samay"},
    "हृदय": {"base": "hridaya", "short": "hridaya"},
    "विषय": {"base": "bishaya", "s": "bisaya"},
    "सिंह": {"base": "singh"},
    "संसार": {"base": "sansar"},
}


# Borrowed words that Nepali writes in Devanagari but people type as in English.
ESTABLISHED_LOANS: Dict[str, str] = {
    "बजेट": "budget", "क्यामेरा": "camera", "मोबाइल": "mobile", "रेडियो": "radio", "टिभी": "tv", "होटल": "hotel",
    "ट्याक्सी": "taxi", "स्कुल": "school", "फोन": "phone", "कप": "cup", "किलोमिटर": "kilometer", "मिटर": "meter",
    "लिटर": "liter", "मिनेट": "minute", "प्रेस": "press", "इमेल": "email", "फोटो": "photo", "गेट": "gate",
    "डाक्टर": "doctor", "बिल": "bill", "बैंक": "bank", "टिकट": "ticket", "मोटरसाइकल": "motorcycle", "साइकल": "cycle",
    "फिलिम": "film", "बाइक": "bike", "सिट": "seat", "सिमेन्ट": "cement", "म्यानेजर": "manager", "मिस": "miss", "सर": "sir",
    "स्वेटर": "sweater", "अपरेसन": "operation", "डिग्री": "degree", "इन्च": "inch", "फिट": "feet",
}
for _nepali, _english in ESTABLISHED_LOANS.items():
    WORD_FORMS[_nepali] = {"base": _english}
WORD_FORMS["नेपालगन्ज"] = {"base": "nepalgunj"}


@dataclass(frozen=True)
class Persona:
    """One consistent typing habit."""

    name: str
    long_a: str = "initial"  # aa: "initial" (aaja, khana), "all" (khaanaa...), "none" (aja)
    long_iu: bool = False  # ee and oo for ी and ू
    chh: str = "chh"  # chh | ch | x
    sh: str = "sh"  # sh | s
    bh: str = "bh"  # bh | v
    ph: str = "ph"  # ph | f
    v: str = "w"  # w | v | b (sound of व)
    nasal: bool = False  # writes ँ as n
    plain_aspirates: bool = False  # tulo for ठूलो
    glide: bool = True  # gayera, not gaera
    sms: bool = False
    drop_middle_a: bool = False  # kasri for कसरी
    split_endings: bool = False  # ghar ma
    punctuation: bool = True
    caps: str = "lower"  # lower | sentence | erratic
    tags: Tuple[str, ...] = ()


PERSONAS: Tuple[Persona, ...] = (
    Persona("standard_mobile"),
    Persona("careful_long_vowels", long_a="all", tags=("long_vowel",)),
    Persona("short_vowels", long_a="none", chh="ch", sh="s", glide=False, tags=("short_vowel", "chh_variation", "sh_s_variation")),
    Persona("x_for_chh", long_a="none", chh="x", tags=("x_for_chh", "short_vowel")),
    Persona("x_v_informal", long_a="none", chh="x", bh="v", ph="f", sh="s", sms=True, punctuation=False,
            tags=("x_for_chh", "v_for_bh", "f_for_ph", "sh_s_variation", "abbreviation")),
    Persona("ee_oo_spelling", long_iu=True, v="v", tags=("repeated_vowels", "long_vowel")),
    Persona("nasal_written", nasal=True, long_a="initial", tags=("nasalization",)),
    Persona("unaspirated", plain_aspirates=True, chh="ch", sh="s", long_a="none", tags=("unaspirated", "chh_variation")),
    Persona("separated_endings", split_endings=True, tags=("separated_words",)),
    Persona("b_for_w", v="b", ph="f", tags=("b_v_variation", "f_for_ph")),
    Persona("missing_vowels", long_a="none", drop_middle_a=True, chh="x", glide=False, sms=True, punctuation=False,
            tags=("missing_vowels", "x_for_chh", "abbreviation")),
    Persona("sentence_case", caps="sentence", tags=("capitalization",)),
    Persona("erratic_case", caps="erratic", chh="ch", long_a="none", tags=("capitalization", "chh_variation")),
    Persona("eastern_habit", v="b", sh="s", chh="chh", bh="v", split_endings=True,
            tags=("regional", "b_v_variation", "v_for_bh", "sh_s_variation", "separated_words")),
)
PERSONA_BY_NAME = {p.name: p for p in PERSONAS}
# How often each habit writes the main Roman text of a pair.
PRIMARY_WEIGHTS = {
    "standard_mobile": 24, "short_vowels": 14, "x_for_chh": 14, "x_v_informal": 10, "separated_endings": 8,
    "sentence_case": 6, "nasal_written": 4, "careful_long_vowels": 4, "ee_oo_spelling": 3, "unaspirated": 3,
    "b_for_w": 4, "missing_vowels": 3, "erratic_case": 1, "eastern_habit": 2,
}
FORMAL_PERSONAS = ("standard_mobile", "sentence_case", "separated_endings", "careful_long_vowels", "b_for_w", "short_vowels")

# People drop the h of the retroflex sounds (tulo, padnu). Nobody types gar for घर.
_PLAIN = {"ठ": "t", "ढ": "d"}


class _Unit(NamedTuple):
    onset: Tuple[str, ...]  # Devanagari consonants
    vowel: str  # "" none (halanta), "ə" inherent, else Latin
    nasal: str  # "", "ँ", "ं", "ः"


def _parse(word: str) -> List[_Unit]:
    chars = [c for c in word if c not in JOINERS and c != "\u093c"]
    units: List[_Unit] = []
    i = 0
    while i < len(chars):
        c = chars[i]
        onset: List[str] = []
        vowel = ""
        if c in CONSONANTS:
            while True:
                onset.append(chars[i])
                i += 1
                if i < len(chars) and chars[i] == HALANTA:
                    i += 1
                    if i < len(chars) and chars[i] in CONSONANTS:
                        continue
                    break
                if i < len(chars) and chars[i] in MATRAS:
                    vowel = MATRAS[chars[i]]
                    i += 1
                else:
                    vowel = "ə"
                break
        elif c in VOWEL_LETTERS:
            vowel = VOWEL_LETTERS[c]
            i += 1
        elif c == "ॐ":
            vowel = "om"
            i += 1
        elif c in "ँंः":
            # A second sign on the same syllable: keep only the first.
            i += 1
            continue
        else:
            i += 1
            continue
        nasal = ""
        if i < len(chars) and chars[i] in "ँंः":
            nasal = chars[i]
            i += 1
        units.append(_Unit(tuple(onset), vowel, nasal))
    return units


_NEGATED_RE = re.compile("न..+(?:नुहोस्|नुहोला|ाऊ|नु|ने|एको|एर|ेको|ेर)$")
# Borrowed words end in these clusters without a vowel: president, report, nepalgunj.
_LOAN_CODAS = frozenset({("न", "ट"), ("स", "ट"), ("न", "ड"), ("र", "ड"), ("र", "ट"), ("क", "स"), ("ल", "ड"), ("ल", "ट"), ("न", "ज")})


def _keeps_final(word: str) -> bool:
    return word in KEEP_FINAL or bool(_KEEP_FINAL_RE.search(word) and word not in _NOT_CONJUNCTIVE)


def _drop_inherent_vowels(word: str, units: List[_Unit], drop_middle: bool) -> List[_Unit]:
    out = list(units)
    last = len(out) - 1
    if last > 0 and out[last].vowel == "ə" and not out[last].nasal and not _keeps_final(word):
        unit = out[last]
        if unit.onset in _LOAN_CODAS:
            out[last] = unit._replace(vowel="")
        elif len(unit.onset) == 1 and unit.onset[0] != "ह" and not (unit.onset[0] == "य" and out[last - 1].vowel in ("i", "ii", "e")):
            out[last] = unit._replace(vowel="")
    bare = re.sub(f"[{JOINERS}]", "", word)
    # Where the known endings begin, counted in units from the end.
    ending_units = {len(_parse(s)) for s in SUFFIX_STARTS if bare.endswith(s) and len(bare) > len(s) + 1}
    first = 1 if _NEGATED_RE.match(bare) else 0  # नपठाउनुहोस् napathaunuhos
    for i in range(last - 1, first, -1):
        unit, following, previous = out[i], out[i + 1], out[i - 1]
        if unit.vowel != "ə" or unit.nasal or len(unit.onset) != 1 or unit.onset[0] in "हव":
            continue
        if not following.vowel or len(following.onset) != 1 or following.onset[0] == "ह" or not previous.vowel:
            continue
        at_ending = (last - i) in ending_units
        followed_by_more = i + 1 < last
        if at_ending or followed_by_more or drop_middle:
            out[i] = unit._replace(vowel="")
    return out


def _onset(consonants: Tuple[str, ...], p: Persona, vowel: str, first: bool) -> str:
    text = "".join(consonants)
    if text.startswith("ज्ञ".replace(HALANTA, "")):
        return "gy" + _onset(consonants[2:], p, vowel, False)
    out = ""
    for index, c in enumerate(consonants):
        if c == "ष" and index and consonants[index - 1] == "क":
            out += "sh" if p.sh == "sh" else "s"
            continue
        latin = CONSONANTS[c]
        if c == "छ":
            latin = p.chh
            # च्छ is one long sound: aachha, not aachchha
            if index and consonants[index - 1] == "च" and out.endswith("ch"):
                out = out[:-2]
        elif c in "शष":
            latin = p.sh
        elif c == "भ":
            latin = p.bh
        elif c == "फ":
            latin = p.ph
        elif c == "व":
            before_y = consonants[index + 1 : index + 2] == ("य",)
            if index:
                latin = "v" if p.v == "v" else "w"  # swasthya: never b after a consonant
            elif p.v == "w" and (vowel in ("i", "ii") or before_y):
                latin = "b"  # bichar, byawastha
            else:
                latin = p.v
        elif c == "ङ" and index + 1 < len(consonants):
            latin = "n"  # angreji, sanket
        elif c == "ञ" and index + 1 < len(consonants):
            latin = "n"
        if p.plain_aspirates and c in _PLAIN:
            latin = _PLAIN[c]
        out += latin
    return out


def _vowel(vowel: str, p: Persona, unit_index: int, units: Sequence[_Unit], onset: bool) -> str:
    if vowel == "ə":
        return "a"
    if vowel == "aa":
        if p.long_a == "all":
            return "aa" if unit_index == 0 and len(units) > 1 else "a"
        if p.long_a == "none":
            return "a"
        closed_monosyllable = len([u for u in units if u.vowel]) == 1 and len(units) > 1
        return "aa" if (unit_index == 0 and (not onset or closed_monosyllable)) else "a"
    if vowel in ("ii", "uu"):
        # Nobody lengthens every final vowel: raamree is not typed, jeevan and phool are.
        if p.long_iu and unit_index + 1 < len(units):
            return "ee" if vowel == "ii" else "oo"
        return vowel[0]
    return vowel


def romanize_word(word: str, persona: Persona = PERSONAS[0]) -> str:
    stem, ending = word, ""
    forms = WORD_FORMS.get(word)
    if not forms:
        for suffix in sorted(SUFFIX_STARTS + ("हरूको", "हरूलाई", "हरूमा", "हरूले"), key=len, reverse=True):
            if word.endswith(suffix) and word[: -len(suffix)] in WORD_FORMS:
                stem, ending = word[: -len(suffix)], suffix
                forms = WORD_FORMS[stem]
                break
    if forms:
        order = []
        if persona.sms:
            order.append("sms")
        if persona.long_a == "all":
            order.append("long")
        if persona.nasal:
            order.append("nasal")
        if persona.sh == "s":
            order.append("s")
        if persona.bh == "v":
            order.append("v")
        if persona.v != "b":
            order.append("w" if persona.v == "v" else "")
        if not persona.glide:
            order.append("short")
        if persona.long_a == "none":
            order.append("noaa")
        order += [persona.chh, "base"]
        base = next(forms[k] for k in order if k in forms)
        return base + (romanize_word(ending, persona) if ending else "")

    units = _drop_inherent_vowels(word, _parse(word), persona.drop_middle_a)
    out = ""
    for i, unit in enumerate(units):
        onset = _onset(unit.onset, persona, unit.vowel, i == 0)
        vowel = _vowel(unit.vowel, persona, i, units, bool(onset))
        if not onset and vowel and out and out[-1] in "aeiou":
            # Two vowels meet: gaera or gayera, aaunu, bhaisi.
            if vowel[0] == "e" and out[-1] in "ai" and persona.glide:
                vowel = "y" + vowel
        out += onset + vowel
        if unit.nasal == "ं":
            following = units[i + 1].onset[:1] if i + 1 < len(units) else ()
            out += "m" if following and following[0] in "पफबभमव" else ("n" if following or persona.nasal else "")
        elif unit.nasal == "ँ" and i + 1 < len(units) and (persona.nasal or units[i + 1].onset[:1] == ("ग",)):
            out += "n"
    return out


# --- Sentences ---------------------------------------------------------------------------------

PROTECTED_RE = re.compile(
    r"""(?:https?://|www\.)[^\s\u0900-\u097f]+[^\s\u0900-\u097f.,?!;:)]   # URL
      | [A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+              # e-mail
      | (?<![\w@])[@\#][A-Za-z_][\w.]*\w                                # handle or tag
      | \b[A-Za-z0-9-]+\.(?:com|org|net|np|io|dev|py|js|ts|txt|pdf|csv|json)(?:\.np)?\b""",
    re.VERBOSE,
)
_TOKEN_RE = re.compile(
    PROTECTED_RE.pattern
    + r"""
      | [\u0900-\u0963\u0970-\u097f\u200c\u200d]+(?:\{[^}]*\})?
      | [0-9\u0966-\u096f]+(?:[.,:/-][0-9\u0966-\u096f]+)*
      | [A-Za-z][A-Za-z0-9'+\#-]*
      | \s+
      | .""",
    re.VERBOSE | re.DOTALL,
)
_ANNOTATION_RE = re.compile(r"\{[^}]*\}")
_DIGITS = str.maketrans("०१२३४५६७८९", "0123456789")
_SPLITTABLE = ("हरूको", "हरूलाई", "हरूले", "हरूमा", "हरू", "लाई", "बाट", "सँग", "सम्म", "देखि", "भन्दा", "को", "का", "की", "मा", "ले")


def strip_annotations(text: str) -> str:
    return _ANNOTATION_RE.sub("", text)


def tokenize(text: str) -> List[str]:
    return [m.group(0) for m in _TOKEN_RE.finditer(text)]


def is_devanagari(token: str) -> bool:
    return any("\u0900" <= c <= "\u0963" or "\u0970" <= c <= "\u097f" for c in token)


def is_protected(token: str) -> bool:
    return bool(PROTECTED_RE.fullmatch(token))


def _fit_annotation(roman: str, p: Persona) -> str:
    """An annotated form is in the everyday spelling; bend it to the persona's main habits."""
    if p.chh != "chh":
        roman = roman.replace("chh", p.chh)
    if p.bh != "bh":
        roman = roman.replace("bh", p.bh)
    if p.sh != "sh":
        roman = roman.replace("sh", "s")
    if p.ph != "ph":
        roman = roman.replace("ph", p.ph)
    if p.long_a == "none":
        roman = roman.replace("aa", "a")
    return roman


def romanize_sentence(text: str, persona: Persona = PERSONAS[0], rng: Optional[random.Random] = None) -> str:
    """Romanizes the Nepali words. Latin words, URLs, e-mails and handles pass through untouched."""
    rng = rng or random.Random(0)
    out: List[str] = []
    start_of_sentence = True
    for token in tokenize(text):
        word_token = False
        if is_protected(token):
            out.append(token)
        elif is_devanagari(token):
            word, _, note = token.partition("{")
            word_token = True
            if note:
                piece = _fit_annotation(note.rstrip("}"), persona)
            elif persona.split_endings and word not in WORD_FORMS:
                suffix = next((s for s in _SPLITTABLE if word.endswith(s) and _splits_cleanly(word, s)), "")
                piece = romanize_word(word[: -len(suffix)] if suffix else word, persona)
                if suffix:
                    piece += " " + romanize_word(suffix, persona)
            else:
                piece = romanize_word(word, persona)
            if persona.caps == "sentence" and start_of_sentence:
                piece = piece[:1].upper() + piece[1:]
            elif persona.caps == "erratic" and rng.random() < 0.3:
                piece = piece[:1].upper() + piece[1:]
            out.append(piece)
        elif token[0] in "0123456789०१२३४५६७८९":
            out.append(token.translate(_DIGITS))
            word_token = True
        elif token == "।":
            out.append("." if persona.punctuation else "\u0000")
            start_of_sentence = True
            continue
        elif token in ",;" and not persona.punctuation:
            continue
        elif token in "–—":
            out.append("-")
        elif token in "‘’“”":
            out.append("'" if token in "‘’" else '"')
        else:
            out.append(token)
        if word_token or token.strip().isalnum():
            start_of_sentence = False
        if token in "?!":
            start_of_sentence = True
    # Without punctuation a full stop at the end vanishes; between sentences people still break.
    joined = "".join(out).rstrip("\u0000 ").replace("\u0000", ".")
    return re.sub(r"\s+", " ", joined).strip()


# Nouns and pronouns that only look as if they ended in a case marker.
_NOT_SUFFIXED = frozenset(
    "हाम्रो एका मौका आमा मामा काका जिम्मा नमूना सीमा महिमा टीका ठेक्का धोका पक्का सबैले अहिले कहिले पहिले "
    "किनमेल सिनेमा जम्मा गरिमा प्रतिमा ढोका झोला नौका बाँकी हल्का एकैका भाका डोको चिसोको बोको ढिकी पोको "
    "झिल्का मुटुको कोको टुक्का उखानटुक्का भूमिका पत्रिका नगरपालिका गाउँपालिका पालिका तालिका चाखलाई ढुक्का "
    "मैले उसले कसले जसले यसले त्यसले उनले किनकि चाहे मलाई भलाई पढाइलाई सलाई रमाइलाई मिठाइलाई मलाईको धमाका इलाका मुद्दामा".split()
)


def _splits_cleanly(word: str, suffix: str) -> bool:
    stem = word[: -len(suffix)]
    if word in _NOT_SUFFIXED or not stem or stem[-1] == HALANTA or word.endswith(("एको", "ेको", "एका", "ेका")):
        return False
    return len(_parse(stem)) >= 2


# --- Typing slips ------------------------------------------------------------------------------

_NEIGHBOURS = {
    "a": "sq", "b": "vn", "c": "xv", "d": "sf", "e": "wr", "g": "fh", "h": "gj", "i": "uo", "j": "hk",
    "k": "jl", "l": "k", "m": "n", "n": "bm", "o": "ip", "p": "o", "r": "et", "s": "ad", "t": "ry",
    "u": "yi", "y": "tu",
}


def make_typo(roman: str, protected: FrozenSet[str], rng: random.Random) -> Optional[Tuple[str, str]]:
    """One slip in one Nepali word: ``(text, kind)``. Latin spans and short words are left alone."""
    words = roman.split(" ")
    targets = [
        i for i, w in enumerate(words) if len(w) >= 5 and w.isalpha() and w.lower() not in protected
    ]
    if not targets:
        return None
    at = rng.choice(targets)
    word = words[at]
    kind = rng.choice(("neighbour_key", "missed_letter", "doubled_letter", "swapped_letters"))
    i = rng.randrange(1, len(word) - 1)
    if kind == "neighbour_key":
        options = _NEIGHBOURS.get(word[i].lower())
        if not options:
            return None
        slipped = word[:i] + rng.choice(options) + word[i + 1 :]
    elif kind == "missed_letter":
        slipped = word[:i] + word[i + 1 :]
    elif kind == "doubled_letter":
        # Doubled vowels are a legitimate habit, so only a consonant counts as a slip.
        if word[i].lower() in "aeiou":
            return None
        slipped = word[:i] + word[i] + word[i:]
    else:
        if word[i] == word[i + 1]:
            return None
        slipped = word[:i] + word[i + 1] + word[i] + word[i + 2 :]
    words[at] = slipped
    return " ".join(words), f"typo_{kind}"


# --- Public entry ------------------------------------------------------------------------------


def pick_primary(rng: random.Random, formal: bool = False) -> Persona:
    names = FORMAL_PERSONAS if formal else tuple(PRIMARY_WEIGHTS)
    return PERSONA_BY_NAME[rng.choices(names, [PRIMARY_WEIGHTS[n] for n in names])[0]]


def variants(
    annotated: str,
    primary_roman: str,
    protected: FrozenSet[str],
    rng: random.Random,
    count: int = 3,
    with_typo: bool = False,
) -> List[RomanVariant]:
    """Up to ``count`` legitimate variants that really differ, and at most one labelled slip."""
    seen = {roman_dedup_key(primary_roman)}
    out: List[RomanVariant] = []
    legitimate = set(seen)
    order = list(PERSONAS)
    rng.shuffle(order)
    for persona in order:
        roman = romanize_sentence(annotated, persona, rng)
        key = roman_dedup_key(roman)
        legitimate.add(key)
        if key in seen or len(out) >= count:
            continue
        seen.add(key)
        out.append(RomanVariant(roman, persona.name, False))
    if with_typo:
        for _ in range(8):
            slip = make_typo(primary_roman, protected, rng)
            # A slip that lands on somebody's normal spelling is not a slip.
            if slip and roman_dedup_key(slip[0]) not in legitimate:
                out.append(RomanVariant(slip[0], slip[1], True))
                break
    return out


def variant_tags(annotated: str, roman: str, persona: Optional[Persona] = None) -> List[str]:
    """Tags for habits that are visible in this very sentence."""
    text = strip_annotations(annotated)
    lower = normalize_roman(roman)
    tags = set()
    for tag, letters in (
        ("x_for_chh", "छ"), ("v_for_bh", "भ"), ("f_for_ph", "फ"), ("chh_variation", "छ"),
        ("sh_s_variation", "शष"), ("b_v_variation", "व"), ("nasalization", "ँं"), ("unaspirated", "ठढ"),
        ("separated_words", ""), ("capitalization", ""), ("abbreviation", ""), ("missing_vowels", ""),
        ("regional", ""), ("long_vowel", "ाीूआईऊ"), ("short_vowel", "ाीूआईऊ"), ("repeated_vowels", "ीूईऊ"),
    ):
        if persona and tag in persona.tags and (not letters or any(c in text for c in letters)):
            tags.add(tag)
    if re.search(r"[A-Za-z]", text):
        tags.add("code_mix")
    if PROTECTED_RE.search(text):
        tags.add("url_or_handle")
    if re.search(r"\d", lower):
        tags.add("numbers")
    if HALANTA in text:
        tags.add("conjunct")
    return sorted(tags)
