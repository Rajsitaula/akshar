#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Interchangeable sources of candidates and of independent verdicts (sections 6 and 16).

- ``LexiconGuidedProvider``  offline, deterministic, free: grammar and curated frames
- ``OllamaProvider``         a model on this machine or in the local network
- ``OpenAICompatProvider``   vLLM, llama.cpp and the like; anything beyond loopback counts as paid
- ``AgentBatchProvider``     prompt shards for coding agents, and the way back in

A generator returns plain candidate dictionaries. It never decides whether they are right.
"""

from __future__ import annotations

import ipaddress
import json
import os
import platform
import random
import re
import shutil
import socket
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter
from pathlib import Path
from typing import Any, Dict, Iterable, Iterator, List, Optional, Sequence, Tuple

import nepali_content as content
import romanizer
from lexicon import Lexicon, VocabularyTracker
from schema import (
    CATEGORIES,
    LENGTH_BUCKETS,
    REGISTERS,
    LanguageSpan,
    RomanVariant,
    SentenceRecord,
    akshar_data_dir,
    stable_uuid,
    utc_now_iso,
    write_text_atomic,
)

DEFAULT_OLLAMA_URL = "http://127.0.0.1:11434"


class ProviderError(RuntimeError):
    pass


class PaidApiRefused(ProviderError):
    """Raised before any byte is sent."""


# --- Candidates --------------------------------------------------------------------------------


def spans_of(unicode_text: str) -> List[LanguageSpan]:
    """Latin stretches of a target, adjacent English words joined (``traffic jam``)."""
    spans: List[LanguageSpan] = []
    run: List[str] = []

    def close() -> None:
        text = "".join(run).strip()
        if text:
            spans.append(LanguageSpan(text, "en"))
        run.clear()

    for token in romanizer.tokenize(unicode_text):
        if romanizer.is_protected(token):
            close()
            spans.append(LanguageSpan(token, "und"))
        elif re.match(r"[A-Za-z]", token):
            run.append(token)
        elif token.isspace() and run:
            run.append(" ")
        else:
            close()
    close()
    unique: Dict[str, LanguageSpan] = {}
    for span in spans:
        unique.setdefault(span.text, span)
    return list(unique.values())


_POSTPOSITIONS = frozenset("को का की मा ले लाई बाट सँग सम्म देखि भन्दा तिर हरू".split())


def fully_nepali_alternative(unicode_text: str) -> Optional[str]:
    """The same sentence with its loanwords in Devanagari, if every one has a known spelling."""
    out: List[str] = []
    tokens = romanizer.tokenize(unicode_text)
    changed = False
    for i, token in enumerate(tokens):
        if romanizer.is_protected(token) or not re.match(r"[A-Za-z]", token):
            if token.isspace() and out and out[-1] in content.LOANWORDS.values() and i + 1 < len(tokens) and tokens[i + 1] in _POSTPOSITIONS:
                continue
            out.append(token)
            continue
        nepali = content.LOANWORDS.get(token.lower())
        if nepali is None:
            return None
        out.append(nepali)
        changed = True
    return "".join(out) if changed else None


def build_record(
    annotated: str,
    category: str,
    register: str,
    rng: random.Random,
    lexicon: Lexicon,
    *,
    method: str,
    model: str,
    template_id: str,
    direction: str,
    roman: str = "",
    typo_rate: float = 0.02,
    typo_variant_rate: float = 0.08,
    license_id: str = "CC0-1.0",
    extra_provenance: Optional[Dict[str, Any]] = None,
) -> SentenceRecord:
    """Everything the provider can say about a sentence without judging it."""
    unicode_text = romanizer.strip_annotations(annotated)
    formal = register in content.FORMAL_REGISTERS
    persona = romanizer.pick_primary(rng, formal)
    if roman:
        tags = romanizer.variant_tags(annotated, roman)
        if "x" in re.sub(r"[A-Za-z]*(?:next|exam|box|fix|tax)[a-z]*", "", roman.lower()):
            tags = sorted(set(tags) | {"x_for_chh"})
    else:
        roman = romanizer.romanize_sentence(annotated, persona, rng)
        tags = romanizer.variant_tags(annotated, roman, persona)
    spans = spans_of(unicode_text)
    protected = frozenset(w.lower() for s in spans for w in s.text.split())

    typo_primary = False
    if rng.random() < typo_rate:
        slip = romanizer.make_typo(roman, protected, rng)
        if slip:
            clean, (roman, kind) = roman, slip
            typo_primary = True
            tags = sorted(set(tags) | {"intentional_typo", kind})
    variants = romanizer.variants(
        annotated, clean if typo_primary else roman, protected, rng,
        count=rng.randint(2, 4), with_typo=not typo_primary and rng.random() < typo_variant_rate,
    )
    if typo_primary:
        variants.insert(0, RomanVariant(clean, "without_slip", False))

    words = VocabularyTracker.content_words(unicode_text)
    ambiguous = sorted(w for w in words if lexicon.rivals(w))
    rare = [w for w in words if lexicon.is_rare(w)]
    has_mix = any(s.lang == "en" for s in spans)
    conjuncts = sum(lexicon.conjuncts(w) for w in unicode_text.split())
    length = len(unicode_text.split())
    if ambiguous:
        difficulty = "ambiguous"
    elif has_mix or rare or conjuncts >= 5 or length >= 25:
        difficulty = "hard"
    elif conjuncts <= 1 and length <= 6:
        difficulty = "easy"
    else:
        difficulty = "medium"
    alternative = fully_nepali_alternative(unicode_text) if has_mix else None
    return SentenceRecord(
        roman_text=roman,
        unicode_text=unicode_text,
        category=category,
        register=register,
        generation_method=method,
        generation_model=model,
        alternative_unicode_targets=[alternative] if alternative else [],
        alternative_roman_variants=variants,
        language_spans=spans,
        difficulty=difficulty,
        has_code_mix=has_mix,
        has_intentional_typo=typo_primary,
        is_ambiguous=bool(ambiguous),
        vocabulary_coverage=sorted(words, key=lambda w: (w not in rare, w))[:16],
        roman_variant_tags=tags,
        license=license_id,
        provenance={
            "origin": "akshar-translit-pipeline",
            "template_id": template_id,
            "direction": direction,
            "roman_habit": "authored" if direction == "roman_first" else persona.name,
            "ambiguous_words": ambiguous,
            **(extra_provenance or {}),
        },
    )


# --- Offline generator -------------------------------------------------------------------------


class LexiconGuidedProvider:
    """Composes sentences from checked grammar, curated phrases and the lexicon's vocabulary.

    It is honest about its size: when a category has no fresh combination left within the caps, the
    pipeline marks it exhausted instead of filling the quota with near copies.
    """

    name = "lexicon_guided"
    model = "akshar-lexicon-guided-v1"

    def __init__(self, lexicon: Lexicon, *, license_id: str = "CC0-1.0", rare_share: float = 0.18, frame_share: float = 0.24):
        self.lexicon = lexicon
        self.license_id = license_id
        self.rare_share = rare_share
        self.frame_share = frame_share
        self._frames: Dict[str, List[Tuple[int, str, str]]] = {c: [] for c in CATEGORIES}
        for i, (category, text, roman) in enumerate(content.FRAMES):
            self._frames[category].append((i, text, roman))
        self._words: Dict[str, List[Tuple[str, str]]] = {c: [] for c in CATEGORIES}
        for i, (category, text) in enumerate(content.NOUN_FRAMES):
            self._words[category].append((f"noun{i}", text))
        for i, (category, text) in enumerate(content.VERB_FRAMES):
            self._words[category].append((f"verb{i}", text))

    # --- slots ---

    def _fill(self, text: str, rng: random.Random, tracker: VocabularyTracker) -> Dict[str, str]:
        values: Dict[str, str] = {}
        digits = str.maketrans("0123456789", "०१२३४५६७८९")

        def number(n: int) -> str:
            return str(n).translate(digits)

        for slot in re.findall(r"<(\w+)>", text):
            if slot in values:
                continue
            base = slot.rstrip("2")
            if base in content.POOLS:
                options = [w for w in content.POOLS[base] if w not in values.values()]
                # The least used first, so that names and places spread evenly.
                options.sort(key=lambda w: (tracker.counts[w], rng.random()))
                values[slot] = rng.choice(options[: max(3, len(options) // 2)])
            elif base == "n":
                values[slot] = number(rng.randint(2, 60))
            elif base == "small":
                values[slot] = number(rng.randint(2, 9))
            elif base == "day":
                values[slot] = number(rng.randint(1, 29))
            elif base == "hour":
                values[slot] = number(rng.randint(5, 12))
            elif base == "minute":
                values[slot] = rng.choice(("१५", "३०", "४५", "१०", "२०"))
            elif base == "price":
                values[slot] = number(rng.choice((50, 120, 250, 350, 500, 750, 900, 1200, 1500, 2500, 4800, 7500, 12000, 25000)))
            elif base == "year":
                values[slot] = number(rng.randint(2001, 2075))
            elif base == "P":
                values[slot] = rng.choice(content.PROVERBS)
            elif base == "N":
                values[slot] = self._fresh_word(self.lexicon.nouns, rng, tracker, values)
            elif base in ("Vn", "Vne", "Vnu"):
                lemma = self._fresh_word(self.lexicon.verbs, rng, tracker, values)
                stem = lemma[:-2]
                # Vowel stems keep the spoken final vowel: खान khana.
                values[slot] = {"Vn": stem + "न", "Vne": stem + "ने", "Vnu": lemma}[base]
                if base == "Vn" and stem[-1] != "\u094d" and stem[-1] != "उ":
                    values[slot] += "{" + romanizer.romanize_word(stem) + "na}"
            else:
                raise KeyError(slot)
        return values

    @staticmethod
    def _fresh_word(pool: Sequence[str], rng: random.Random, tracker: VocabularyTracker, taken: Dict[str, str]) -> str:
        """Prefers words not used yet; rare words sit at the front of the pool."""
        best = None
        for _ in range(12):
            # Two draws, the smaller wins: twice the weight on the rare half.
            word = pool[min(rng.randrange(len(pool)), rng.randrange(len(pool)))]
            if word in taken.values():
                continue
            rank = (tracker.counts[word], -Lexicon.conjuncts(word))
            if best is None or rank < best[0]:
                best = (rank, word)
            if not tracker.counts[word]:
                break
        return best[1] if best else pool[0]

    @staticmethod
    def _put(text: str, values: Dict[str, str], romanize=None) -> str:
        return re.sub(r"<(\w+)>", lambda m: romanize(values[m.group(1)]) if romanize else values[m.group(1)], text)

    # --- composition ---

    def _phrase(self, category: str, rng: random.Random, tracker: VocabularyTracker, avoid: Iterable[int] = ()) -> Tuple[int, str, content.Verb]:
        phrases = content.VERB_PHRASES[category]
        free = [i for i in range(len(phrases)) if i not in set(avoid)]
        i = rng.choice(free)
        text, stem = phrases[i]
        return i, self._put(text, self._fill(text, rng, tracker)), content.verb(stem)

    def _subject(self, category: str, rng: random.Random, persons: Optional[Iterable[int]] = None) -> content.Subject:
        if category == "names_places":
            pool = content.PRONOUNS + tuple(content.Subject(n, n + "ले", 4) for n in content.POOLS["name"][::2])
        else:
            pool = content.SUBJECTS.get(category, content.SUBJECTS["default"])
        if persons is not None:
            wanted = [s for s in pool if s.person in persons] or [s for s in content.PRONOUNS if s.person in persons]
            return rng.choice(wanted)
        return rng.choice(pool)

    def _compose(self, category: str, rng: random.Random, tracker: VocabularyTracker) -> Tuple[str, str]:
        informal = content.CATEGORY_REGISTER.get(category, "conversational") in ("informal", "conversational")
        patterns = [
            ("statement", 18), ("sequence", 16), ("and_then", 10), ("but_not", 8), ("after", 8), ("ability", 5),
            ("obligation", 6), ("forgot", 4), ("began", 4), ("plan", 4), ("paragraph", 9),
        ]
        if category not in ("news_journalism", "nepali_literature"):
            patterns += [("yes_no", 7), ("wh", 7), ("imperative", 8), ("wish", 5)]
        if category == "questions_commands":
            patterns = [("yes_no", 24), ("wh", 26), ("imperative", 34), ("obligation", 6), ("two_commands", 10)]
        names, weights = zip(*patterns)
        pattern = rng.choices(names, weights)[0]
        a, first, v1 = self._phrase(category, rng, tracker)
        b, second, v2 = self._phrase(category, rng, tracker, (a,))
        template = f"{category}:{pattern}:{a}"

        def who(subject: content.Subject, tense: str, main: content.Verb) -> str:
            return subject.ergative if main.transitive and tense in content.ERGATIVE_TENSES else subject.nominative

        def lead(subject_text: str, tense: str, chance: float = 0.75) -> str:
            if rng.random() > chance:
                return subject_text
            when = rng.choice(content.TIMES[tense])
            return f"{when} {subject_text}" if rng.random() < 0.6 else f"{subject_text} {when}"

        if pattern == "statement":
            tense = rng.choice(content.TENSES)
            s = self._subject(category, rng)
            text = f"{lead(who(s, tense, v1), tense, 0.95)} {first} {v1.finite(tense, s.person)}"
        elif pattern == "sequence":
            tense = rng.choice(("past", "present", "future", "perfect"))
            s = self._subject(category, rng)
            text = f"{lead(who(s, tense, v2), tense)} {first} {v1.having()} {second} {v2.finite(tense, s.person)}"
            template += f":{b}"
        elif pattern == "and_then":
            tense = rng.choice(("past", "future"))
            s = self._subject(category, rng)
            link = rng.choice(content.CONNECTIVES)
            text = (f"{lead(who(s, tense, v1), tense)} {first} {v1.finite(tense, s.person)}, {link} "
                    f"{second} {v2.finite(tense, s.person)}")
            template += f":{b}"
        elif pattern == "but_not":
            s = self._subject(category, rng)
            text = (f"{lead(who(s, 'past', v1), 'past')} {first} {v1.finite('past', s.person)}, तर "
                    f"{second} {v2.finite('past_negative', s.person)}")
            template += f":{b}"
        elif pattern == "after":
            s = self._subject(category, rng)
            tense = rng.choice(("future", "present"))
            text = f"{first} {v1.after()} {who(s, tense, v2)} {second} {v2.finite(tense, s.person)}"
            template += f":{b}"
        elif pattern == "ability":
            s = self._subject(category, rng)
            tense = rng.choice(("present", "present_negative", "past_negative"))
            can = content.verb("सक्")
            text = f"{lead(who(s, tense, v1), tense, 0.6)} {first} {v1.infinitive()} {can.finite(tense, s.person)}"
        elif pattern == "obligation":
            s = self._subject(category, rng)
            must = rng.choice(("पर्छ", "पर्नेछ", "पर्‍यो", "पर्दैन"))
            subject = s.ergative if v1.transitive else s.nominative
            when = rng.choice(content.TIMES["future"])
            text = f"{subject} {when} {first} {v1.nu()}{must}"
        elif pattern == "forgot":
            s = self._subject(category, rng)
            text = f"{lead(s.ergative, 'past')} {first} {v1.infinitive()} {content.verb('बिर्स्').finite('past', s.person)}"
        elif pattern == "began":
            s = self._subject(category, rng)
            tense = rng.choice(("past", "perfect"))
            text = f"{lead(who(s, tense, v1), tense)} {first} {v1.infinitive()} {content.verb('थाल्').finite(tense, s.person)}"
        elif pattern == "plan":
            text = f"{rng.choice(content.TIMES['future'])} {first} {v1.ne()} {rng.choice(('विचार छ', 'योजना छ', 'कुरा भएको छ', 'बेला भयो'))}"
        elif pattern == "yes_no":
            s = self._subject(category, rng, (2, 3, 2, 3, 4, 5, 6))
            tense = rng.choice(("past", "present", "perfect", "future", "progressive"))
            text = f"{rng.choice(('के ', '', ''))}{lead(who(s, tense, v1), tense, 0.8)} {first} {v1.finite(tense, s.person)}"
            return text + "?", template
        elif pattern == "wh":
            s = self._subject(category, rng, (2, 3, 4, 5, 6))
            tense = rng.choice(("past", "present", "past_negative"))
            word = "किन" if tense == "past_negative" else rng.choice(content.QUESTION_WORDS)
            # "Every Saturday when ...?" asks for a time it already names.
            text = f"{lead(who(s, tense, v1), tense, 0 if word == 'कहिले' else 0.4)} {word} {first} {v1.finite(tense, s.person)}"
            return text + "?", template
        elif pattern in ("imperative", "two_commands"):
            polite = not informal or rng.random() < 0.6
            negative = rng.random() < 0.2
            when = rng.choice(("", "", "भोलि ", "अहिले नै ", "एक पटक ", "बिस्तारै ", "छिटो "))
            text = f"{when}{first} {v1.imperative(polite, negative)}"
            if pattern == "two_commands":
                text = f"{first} {v1.having()} {second} {v2.imperative(polite)}"
                template += f":{b}"
            if polite and rng.random() < 0.25:
                text = "कृपया " + text
            elif informal:
                text = self._chatty(text, rng, 0.45)
            return text + rng.choice(("।", "।", "!")), template
        elif pattern == "wish":
            to = rng.choice(("मलाई", "हामीलाई", "उसलाई", "उहाँलाई"))
            text = f"{to} {rng.choice(('', 'आज ', 'अहिले ', 'साँच्चै '))}{first} {v1.infinitive()} मन {rng.choice(('लाग्यो', 'छ', 'छैन', 'लाग्दैन'))}"
        else:  # paragraph
            s = self._subject(category, rng)
            c, third, v3 = self._phrase(category, rng, tracker, (a, b))
            d, fourth, v4 = self._phrase(category, rng, tracker, (a, b, c))
            e, fifth, v5 = self._phrase(category, rng, tracker, (a, b, c, d))
            p = s.person
            linked = rng.choice(("त्यसपछि", "अनि", "केही बेरपछि"))
            text = (
                f"{lead(who(s, 'past', v1), 'past', 1)} {first} {v1.finite('past', p)}। "
                f"{linked} {who(s, 'past', v2)} {second} {v2.finite('past', p)} र {third} {v3.finite('past', p)}। "
                f"समय नपुगेर {who(s, 'past_negative', v4)} {fourth} {v4.finite('past_negative', p)}। "
                f"{rng.choice(content.TIMES['future'])} {who(s, 'future', v5)} {fifth} {v5.finite('future', p)}"
            )
            return text + "।", f"{template}:{b}:{c}"
        if informal:
            text = self._chatty(text, rng, 0.25)
        return text + "।", template

    @staticmethod
    def _chatty(text: str, rng: random.Random, chance: float) -> str:
        roll = rng.random()
        if roll < chance / 2:
            return f"{rng.choice(content.OPENERS)}, {text}"
        if roll < chance:
            return f"{text} {rng.choice(content.CLOSERS)}"
        return text

    # --- public ---

    def generate_one(self, category: str, rng: random.Random, tracker: VocabularyTracker) -> SentenceRecord:
        register = content.CATEGORY_REGISTER.get(category, "conversational")
        roll = rng.random()
        roman = ""
        if self._words[category] and roll < self.rare_share:
            key, text = rng.choice(self._words[category])
            annotated = self._put(text, self._fill(text, rng, tracker))
            template, source = f"vocab:{key}", "vocabulary_frame"
        elif category == "humour_idioms" and roll < 0.45:
            i = rng.randrange(len(content.PROVERB_FRAMES))
            text = content.PROVERB_FRAMES[i]
            values = self._fill(text, rng, tracker)
            annotated = self._put(text, values)
            template, source = f"proverb:{content.PROVERBS.index(values['P'])}", "proverb"
        elif self._frames[category] and roll < self.rare_share + self.frame_share:
            i, text, roman = rng.choice(self._frames[category])
            values = self._fill(text, rng, tracker)
            annotated = self._put(text, values)
            if roman:
                persona = romanizer.pick_primary(rng)
                roman = self._put(roman, values, lambda v: romanizer.romanize_sentence(v, persona, rng))
            template, source = f"frame:{i}", "curated_frame"
        else:
            annotated, template = self._compose(category, rng, tracker)
            source = "composed_clause"
        return build_record(
            annotated, category, register, rng, self.lexicon,
            method=self.name, model=self.model, template_id=template,
            direction="roman_first" if roman else "unicode_first", roman=roman, license_id=self.license_id,
            extra_provenance={"source_kind": source},
        )


# --- Prompts shared by every language model ----------------------------------------------------

GENERATION_RULES = """You write parallel data for a Nepali keyboard: what a Nepali speaker types in Roman letters on a phone, and the exact same words in Devanagari.
Rules:
- unicode_text is a transliteration of roman_text: same words, same order, same meaning. No translation, no paraphrase, no grammar correction. If the wording is colloquial or imperfect keep it, and put a corrected version only into corrected_grammar_text.
- Natural everyday sentences of the requested category. No textbook filler, no lists of words, no two sentences built on one pattern.
- Roman text the way people really type: mixed ch/chh/x, sh/s, bh/v, ph/f, long and short vowels, dropped nasals. Not a scholarly transliteration.
- English words, product names, URLs, e-mails and handles that the writer means as English stay in Latin script in both texts and are listed in language_spans.
- Statements end with । in Devanagari.
- alternative_roman_variants: 2 to 4 other real ways to type the sentence. isIntentionalTypo is true only for a slip of the finger, false for a spelling habit.
- No real private persons, phone numbers, addresses, insults or sexual content. Do not copy sentences from any book, website, benchmark or dataset.
"""

OUTPUT_FORMAT = {
    "items": [
        {
            "roman_text": "maile aaja office ma meeting attend gare",
            "unicode_text": "मैले आज office मा meeting attend गरेँ।",
            "alternative_unicode_targets": ["मैले आज अफिसमा मिटिङ अटेन्ड गरेँ।"],
            "alternative_roman_variants": [{"roman": "maile aja office ma meeting attend garen", "variantType": "nasal_written", "isIntentionalTypo": False}],
            "corrected_grammar_text": None,
            "language_spans": [{"text": "office", "lang": "en", "preserveLatin": True}],
            "category": "business_office",
            "register": "conversational",
        }
    ]
}

VALIDATION_RULES = """You check pairs of Romanized Nepali and Devanagari that somebody else wrote. Judge each pair on its own.
correct is true only if the Devanagari holds exactly the words of the Roman text, spelled by the standard of Nepali (हिज्जे, ह्रस्व/दीर्घ, चन्द्रबिन्दु, विभक्ति joined), with English kept where English was meant. A translation or a paraphrase is not correct. Colloquial wording is not an error.
natural is false for sentences no speaker would say. If several targets are right, list them in alternatives.
Answer for every id: {"verdicts": [{"id": "...", "correct": true, "natural": true, "score": 0.0-1.0, "issues": ["..."], "proposed_unicode": null, "alternatives": []}]}
"""


def generation_prompt(category: str, count: int, vocabulary: Sequence[str], length: str = "medium", register: str = "conversational") -> str:
    words = ", ".join(vocabulary) or "(free choice)"
    return (
        f"{GENERATION_RULES}\nWrite {count} pairs. Category: {category}. Register: {register}. Length: {length} "
        f"(short: up to 5 words, medium: 6 to 25, paragraph: several sentences).\n"
        f"Use each of these words in some sentence where it fits naturally: {words}\n"
        f"Answer with JSON only, in this shape:\n{json.dumps(OUTPUT_FORMAT, ensure_ascii=False)}"
    )


def validation_prompt(pairs: Sequence[Dict[str, str]]) -> str:
    return VALIDATION_RULES + "\nPairs:\n" + "\n".join(json.dumps(p, ensure_ascii=False) for p in pairs)


def parse_json_answer(text: str) -> Any:
    """The JSON of a model's answer, also when it is fenced or cut off after some complete items."""
    text = re.sub(r"^\s*```(?:json)?|```\s*$", "", text.strip(), flags=re.MULTILINE).strip()
    try:
        return json.loads(text)
    except ValueError:
        pass
    decoder = json.JSONDecoder()
    items, at = [], text.find("[")
    while at != -1:
        at = text.find("{", at)
        if at == -1:
            break
        try:
            value, at = decoder.raw_decode(text, at)
        except ValueError:
            break
        items.append(value)
    if not items:
        raise ProviderError("the answer holds no usable JSON")
    return {"items": items, "verdicts": items, "recovered": True}


def record_from_answer(item: Any, *, method: str, model: str, license_id: str, category: str = "", provenance: Optional[Dict[str, Any]] = None) -> SentenceRecord:
    """Turns a model's item into a raw record. Claims about its own quality are dropped."""
    if not isinstance(item, dict):
        raise ValueError("item is not an object")
    roman, unicode_text = item.get("roman_text"), item.get("unicode_text")
    if not isinstance(roman, str) or not isinstance(unicode_text, str) or not roman.strip() or not unicode_text.strip():
        raise ValueError("roman_text or unicode_text is missing")
    chosen = item.get("category") or category
    if chosen not in CATEGORIES:
        raise ValueError(f"unknown category {chosen!r}")
    register = item.get("register")
    variants = []
    for v in item.get("alternative_roman_variants") or []:
        # Without a clear statement whether it is a slip, a variant is unusable.
        if isinstance(v, dict) and isinstance(v.get("roman"), str) and isinstance(v.get("isIntentionalTypo"), bool):
            variants.append(RomanVariant(v["roman"].strip(), str(v.get("variantType") or "model_variant"), v["isIntentionalTypo"], "model"))
    spans = []
    for s in item.get("language_spans") or []:
        if isinstance(s, dict) and isinstance(s.get("text"), str) and s["text"].strip():
            spans.append(LanguageSpan(s["text"].strip(), str(s.get("lang") or "en"), bool(s.get("preserveLatin", True))))
    known = {s.text for s in spans}
    spans += [s for s in spans_of(unicode_text) if s.text not in known and not any(s.text in k for k in known)]
    grammar = item.get("corrected_grammar_text")
    return SentenceRecord(
        roman_text=roman,
        unicode_text=unicode_text,
        category=chosen,
        register=register if register in REGISTERS else content.CATEGORY_REGISTER.get(chosen, "conversational"),
        generation_method=method,
        generation_model=model,
        alternative_unicode_targets=[t for t in item.get("alternative_unicode_targets") or [] if isinstance(t, str) and t.strip()],
        alternative_roman_variants=variants,
        corrected_grammar_text=grammar if isinstance(grammar, str) and grammar.strip() else None,
        language_spans=spans,
        has_code_mix=any(s.lang == "en" for s in spans),
        vocabulary_coverage=sorted(VocabularyTracker.content_words(unicode_text))[:16],
        roman_variant_tags=romanizer.variant_tags(unicode_text, roman),
        license=license_id,
        provenance={"origin": "akshar-translit-pipeline", "direction": "model", **(provenance or {})},
    )


# --- HTTP models -------------------------------------------------------------------------------


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):  # noqa: D401
        raise ProviderError("the endpoint answered with a redirect, which is not followed")


def _host_kind(url: str) -> str:
    """``loopback``, ``private`` or ``public``. Every resolved address has to agree."""
    parts = urllib.parse.urlsplit(url)
    if parts.scheme not in ("http", "https") or not parts.hostname:
        raise ProviderError(f"not an http(s) endpoint: {url}")
    try:
        found = {info[4][0].split("%")[0] for info in socket.getaddrinfo(parts.hostname, None)}
    except OSError:
        return "public"
    addresses = [ipaddress.ip_address(a) for a in found]
    if all(a.is_loopback for a in addresses):
        return "loopback"
    return "private" if all(a.is_private or a.is_loopback for a in addresses) else "public"


class _HttpModel:
    method = ""

    def __init__(self, base_url: str, model: str, *, timeout: float = 600, retries: int = 3, license_id: str = "CC0-1.0"):
        self.base_url = base_url.rstrip("/")
        self.model = model
        self.timeout = timeout
        self.retries = retries
        self.license_id = license_id
        self.usage: Counter = Counter()
        # No proxy: a request meant for this machine must not leave it through one.
        self._opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), _NoRedirect)

    def _headers(self) -> Dict[str, str]:
        return {"Content-Type": "application/json"}

    def _post(self, path: str, body: Dict[str, Any]) -> Dict[str, Any]:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        last: Exception = ProviderError("no attempt was made")
        for attempt in range(self.retries):
            started = time.monotonic()
            self.usage["requests"] += 1
            try:
                request = urllib.request.Request(self.base_url + path, data=data, headers=self._headers())
                with self._opener.open(request, timeout=self.timeout) as response:
                    answer = json.loads(response.read())
                self.usage["latency_ms"] += int(1000 * (time.monotonic() - started))
                return answer
            except urllib.error.HTTPError as error:
                last = ProviderError(f"HTTP {error.code} from {self.base_url}")
                if error.code < 500 and error.code != 429:
                    break
            except (urllib.error.URLError, OSError, ValueError) as error:
                last = ProviderError(f"{type(error).__name__} from {self.base_url}: {error}")
            self.usage["failed_requests"] += 1
            if attempt + 1 < self.retries:
                time.sleep(min(30, 2**attempt))
        raise last

    def _chat(self, prompt: str, temperature: float) -> str:
        raise NotImplementedError

    def _ask(self, prompt: str, temperature: float) -> Any:
        """One more try when the text of the answer is unusable."""
        for attempt in range(2):
            try:
                return parse_json_answer(self._chat(prompt, temperature))
            except ProviderError:
                self.usage["unusable_answers"] += 1
                if attempt:
                    raise

    def generate(self, category: str, count: int, vocabulary: Sequence[str] = (), length: str = "medium") -> Tuple[List[SentenceRecord], List[Dict[str, str]]]:
        """Records, and the items that could not be read together with the reason."""
        register = content.CATEGORY_REGISTER.get(category, "conversational")
        answer = self._ask(generation_prompt(category, count, vocabulary, length, register), 0.9)
        records, failures = [], []
        items = answer.get("items", []) if isinstance(answer, dict) else answer
        for item in items if isinstance(items, list) else []:
            try:
                records.append(record_from_answer(item, method=self.method, model=self.model, license_id=self.license_id, category=category))
            except ValueError as error:
                failures.append({"reason": str(error), "item": json.dumps(item, ensure_ascii=False)[:2000]})
        return records, failures

    def validate(self, records: Sequence[SentenceRecord]) -> Dict[str, Dict[str, Any]]:
        """Verdicts by sentence id. A model never judges what it generated itself."""
        own = [r for r in records if r.generation_model == self.model]
        if own:
            raise ProviderError(f"{self.model} generated {len(own)} of these pairs and cannot validate them")
        pairs = [{"id": r.sentence_id, "roman_text": r.roman_text, "unicode_text": r.unicode_text} for r in records]
        answer = self._ask(validation_prompt(pairs), 0.0)
        verdicts = answer.get("verdicts", []) if isinstance(answer, dict) else answer
        asked = {p["id"] for p in pairs}
        return {v["id"]: clean_verdict(v) for v in verdicts if isinstance(v, dict) and v.get("id") in asked and isinstance(v.get("correct"), bool)}


def clean_verdict(raw: Dict[str, Any]) -> Dict[str, Any]:
    score = raw.get("score")
    if isinstance(score, bool) or not isinstance(score, (int, float)):
        score = 1.0 if raw["correct"] else 0.0
    proposed = raw.get("proposed_unicode")
    return {
        "correct": raw["correct"],
        "natural": raw.get("natural") is not False,
        "score": min(1.0, max(0.0, float(score))),
        "issues": [str(i)[:300] for i in raw.get("issues") or []][:10],
        "proposed_unicode": proposed if isinstance(proposed, str) and proposed.strip() else None,
        "alternatives": [a for a in raw.get("alternatives") or [] if isinstance(a, str)][:5],
    }


class OllamaProvider(_HttpModel):
    method = "ollama"

    def __init__(self, model: str, base_url: str = DEFAULT_OLLAMA_URL, **options: Any):
        super().__init__(base_url, model, **options)
        if _host_kind(self.base_url) == "public":
            raise PaidApiRefused("Ollama is used on this machine or in the local network only")

    def _chat(self, prompt: str, temperature: float) -> str:
        answer = self._post("/api/chat", {
            "model": self.model, "stream": False, "format": "json", "options": {"temperature": temperature},
            "messages": [{"role": "user", "content": prompt}],
        })
        self.usage["prompt_tokens"] += int(answer.get("prompt_eval_count") or 0)
        self.usage["completion_tokens"] += int(answer.get("eval_count") or 0)
        message = answer.get("message")
        if not isinstance(message, dict) or not isinstance(message.get("content"), str):
            raise ProviderError("unexpected answer from Ollama")
        return message["content"]


class OpenAICompatProvider(_HttpModel):
    """The key, if one is needed, comes from ``AKSHAR_LLM_API_KEY`` and is never stored or printed."""

    method = "openai_compat"

    def __init__(self, base_url: str, model: str, *, allow_paid_api: bool = False, **options: Any):
        super().__init__(base_url, model, **options)
        if _host_kind(self.base_url) != "loopback" and not allow_paid_api:
            raise PaidApiRefused(
                f"{urllib.parse.urlsplit(base_url).hostname} is not this machine and may cost money. "
                "Get approval, then pass allow_paid_api=True (--allow-paid-api)."
            )

    def _headers(self) -> Dict[str, str]:
        headers = super()._headers()
        key = os.environ.get("AKSHAR_LLM_API_KEY")
        if key:
            headers["Authorization"] = f"Bearer {key}"
        return headers

    def _chat(self, prompt: str, temperature: float) -> str:
        answer = self._post("/chat/completions", {
            "model": self.model, "temperature": temperature, "response_format": {"type": "json_object"},
            "messages": [{"role": "user", "content": prompt}],
        })
        usage = answer.get("usage") or {}
        self.usage["prompt_tokens"] += int(usage.get("prompt_tokens") or 0)
        self.usage["completion_tokens"] += int(usage.get("completion_tokens") or 0)
        try:
            return answer["choices"][0]["message"]["content"]
        except (KeyError, IndexError, TypeError) as error:
            raise ProviderError("unexpected answer from the endpoint") from error


# --- Agent shards ------------------------------------------------------------------------------


class AgentBatchProvider:
    """Files that carry work to coding agents and back.

    ``generation/<shard>.prompt.jsonl``  one task per line; the agent writes ``<shard>.completed.jsonl``
    ``validation/<shard>.prompt.jsonl``  pairs without scores, status or Akshar's output

    The first line of a completed file names the model: ``{"type":"meta","model":"..."}``.
    """

    method = "agent_batch"

    def __init__(self, folder: Path, license_id: str = "CC0-1.0"):
        self.folder = folder
        self.license_id = license_id

    def export_generation(self, target: int, per_task: int, tasks_per_shard: int, lexicon: Lexicon, tracker: VocabularyTracker, seed: int, prefix: str = "gen") -> List[Path]:
        rng = random.Random(f"shards:{seed}:{prefix}")
        tasks = []
        while sum(t["count"] for t in tasks) < target:
            number = len(tasks)
            category = CATEGORIES[number % len(CATEGORIES)]
            words = [LexiconGuidedProvider._fresh_word(lexicon.nouns, rng, tracker, {}) for _ in range(max(2, per_task // 2))]
            words += [LexiconGuidedProvider._fresh_word(lexicon.verbs, rng, tracker, {}) for _ in range(max(1, per_task // 4))]
            count = min(per_task, target - sum(t["count"] for t in tasks))
            length = rng.choices(LENGTH_BUCKETS, (30, 55, 15))[0]
            register = content.CATEGORY_REGISTER.get(category, "conversational")
            tasks.append({
                "type": "generation_task", "task_id": stable_uuid("task", prefix, str(seed), str(number)), "category": category,
                "register": register, "length_bucket": length, "count": count, "seed_vocabulary": words,
                "direction": "roman_first" if number % 2 else "unicode_first",
                "prompt": generation_prompt(category, count, words, length, register),
            })
        return self._write("generation", prefix, tasks, tasks_per_shard)

    def export_validation(self, records: Iterable[SentenceRecord], pairs_per_shard: int, prefix: str = "val") -> List[Path]:
        rows = [{"type": "validation_item", "id": r.sentence_id, "roman_text": r.roman_text, "unicode_text": r.unicode_text} for r in records]
        paths = self._write("validation", prefix, rows, pairs_per_shard)
        (self.folder / "validation" / "INSTRUCTIONS.md").write_text(
            VALIDATION_RULES + "\nWrite `<shard>.completed.jsonl`: first `{\"type\":\"meta\",\"model\":\"<your model id>\"}`, "
            "then one verdict object per line. Your model must differ from the generating one.\n", encoding="utf-8")
        return paths

    def _write(self, kind: str, prefix: str, rows: List[Dict[str, Any]], size: int) -> List[Path]:
        paths = []
        for start in range(0, len(rows), size):
            path = self.folder / kind / f"{prefix}-{start // size:05d}.prompt.jsonl"
            write_text_atomic(path, (json.dumps(row, ensure_ascii=False) + "\n" for row in rows[start : start + size]))
            paths.append(path)
        if kind == "generation":
            (self.folder / kind / "INSTRUCTIONS.md").write_text(
                GENERATION_RULES + "\nFor `<shard>.prompt.jsonl` write `<shard>.completed.jsonl`: first "
                "`{\"type\":\"meta\",\"model\":\"<your model id>\"}`, then one pair per line in this shape, with the `task_id` it answers:\n\n```json\n"
                + json.dumps({"task_id": "...", **OUTPUT_FORMAT["items"][0]}, ensure_ascii=False, indent=1) + "\n```\n"
                "Do not open benchmark or evaluation files while you work.\n", encoding="utf-8")
        return paths

    @staticmethod
    def _read(path: Path) -> Tuple[str, Iterator[Tuple[int, Any, str]]]:
        """The model's name, and ``(line number, value, raw)``; ``value`` is ``None`` when unreadable."""
        lines = path.read_text(encoding="utf-8-sig").splitlines()
        try:
            meta = json.loads(lines[0]) if lines else {}
        except ValueError:
            meta = {}
        model = meta.get("model") if isinstance(meta, dict) and meta.get("type") == "meta" else None
        if not isinstance(model, str) or not model.strip():
            raise ProviderError(f"{path.name}: the first line must name the model that did the work")

        def rows() -> Iterator[Tuple[int, Any, str]]:
            for number, line in enumerate(lines[1:], 2):
                if line.strip():
                    try:
                        yield number, json.loads(line), line
                    except ValueError:
                        yield number, None, line

        return model.strip(), rows()

    def read_generation(self, path: Path) -> Tuple[str, List[SentenceRecord], List[Dict[str, str]]]:
        model, rows = self._read(path)
        records, failures = [], []
        for number, item, raw in rows:
            try:
                records.append(record_from_answer(
                    item, method=self.method, model=model, license_id=self.license_id,
                    provenance={"shard": path.name, "line": number, "task_id": str((item or {}).get("task_id", ""))[:64]},
                ))
            except (ValueError, AttributeError) as error:
                failures.append({"reason": f"{path.name}:{number}: {error}", "item": raw[:2000]})
        return model, records, failures

    def read_validation(self, path: Path) -> Tuple[str, Dict[str, Dict[str, Any]], List[Dict[str, str]]]:
        model, rows = self._read(path)
        verdicts, failures = {}, []
        for number, item, raw in rows:
            if isinstance(item, dict) and isinstance(item.get("id"), str) and isinstance(item.get("correct"), bool):
                verdicts[item["id"]] = clean_verdict(item)
            else:
                failures.append({"reason": f"{path.name}:{number}: needs id and correct (true/false)", "item": raw[:2000]})
        return model, verdicts, failures


# --- Hardware ----------------------------------------------------------------------------------


def _memory_gib() -> Tuple[float, float]:
    try:
        rows = dict(line.split(":", 1) for line in Path("/proc/meminfo").read_text().splitlines())
        return tuple(int(rows[k].split()[0]) / 1048576 for k in ("MemTotal", "MemAvailable"))  # type: ignore[return-value]
    except (OSError, KeyError, ValueError):
        return 0.0, 0.0


def _board() -> str:
    for path in ("/proc/device-tree/model", "/sys/devices/virtual/dmi/id/product_name"):
        try:
            return Path(path).read_text(errors="replace").strip("\x00\n ")
        except OSError:
            continue
    return platform.machine()


def probe_hardware_and_ollama(ollama_url: str = DEFAULT_OLLAMA_URL, data_dir: Optional[Path] = None) -> Dict[str, Any]:
    """What this machine has. Model speeds are estimates by memory class, marked as such."""
    total, available = _memory_gib()
    folder = data_dir or akshar_data_dir()
    while not folder.exists():
        folder = folder.parent
    disk = shutil.disk_usage(folder)
    ollama: Dict[str, Any] = {"url": ollama_url, "binary": shutil.which("ollama"), "reachable": False, "models": []}
    if _host_kind(ollama_url) != "public":
        try:
            opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), _NoRedirect)
            with opener.open(ollama_url.rstrip("/") + "/api/tags", timeout=3) as response:
                tags = json.loads(response.read())
            ollama["reachable"] = True
            ollama["models"] = [{"name": m.get("name"), "size_gib": round((m.get("size") or 0) / 2**30, 2)} for m in tags.get("models", [])]
        except (OSError, ValueError, ProviderError) as error:
            ollama["error"] = f"{type(error).__name__}: {error}"
    gpu = shutil.which("nvidia-smi") is not None

    if gpu:
        model_class, pairs_per_hour, basis = "7B to 14B at 4 bit on the GPU", (1500, 6000), "estimate"
    elif available >= 24:
        model_class, pairs_per_hour, basis = "7B at 4 bit on the CPU", (60, 250), "estimate"
    elif available >= 6:
        model_class, pairs_per_hour, basis = "3B to 4B at 4 bit on the CPU", (30, 120), "estimate"
    else:
        model_class, pairs_per_hour, basis = "1B to 2B at 4 bit on the CPU", (20, 80), "estimate"
    advice = []
    if not ollama["reachable"]:
        advice.append("Ollama does not answer here: use lexicon_guided and agent shards, or point --ollama-url at a stronger machine in the local network.")
    if not gpu and available < 24:
        advice.append("Models that fit this memory are weak at Nepali spelling. Do not use them as the only validator.")
    low, high = pairs_per_hour
    advice.append(f"100,000 pairs from a local model of this class: about {100_000 / high / 24:.0f} to {100_000 / low / 24:.0f} days ({basis}, not measured).")
    return {
        "checked_at": utc_now_iso(),
        "board": _board(),
        "machine": platform.machine(),
        "python": platform.python_version(),
        "node": shutil.which("node"),
        "cpu_count": os.cpu_count(),
        "memory_total_gib": round(total, 2),
        "memory_available_gib": round(available, 2),
        "disk_free_gib": round(disk.free / 2**30, 1),
        "gpu": gpu,
        "ollama": ollama,
        "recommendation": {
            "local_model_class": model_class,
            "local_model_pairs_per_hour": {"low": low, "high": high, "basis": basis},
            "default_provider": "ollama" if gpu and ollama["models"] else "lexicon_guided",
            "diagnostic_processes": max(1, min(4, int(available // 0.5), (os.cpu_count() or 2) // 2)),
            "advice": advice,
        },
    }
