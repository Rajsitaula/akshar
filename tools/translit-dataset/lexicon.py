#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Akshar's shipped lexicons as a guide for generation and as a spelling witness (section 7).

Reads only the four files that ship in the app. Their build already excludes quarantined and
share-alike sources; licences per source are in the ``PROVENANCE.json`` next to them.
"""

from __future__ import annotations

import functools
import re
from collections import Counter, defaultdict
from pathlib import Path
from typing import Dict, Iterable, List, NamedTuple, Optional, Set, Tuple

from schema import REPO_ROOT, corpus

DICT_DIR = REPO_ROOT / "app" / "src" / "main" / "assets" / "ime" / "dict"

# High nibble of the flags byte: tools/dict-pipeline/tiers.py
TIER_COMMON, TIER_RARE, TIER_INFLECTED, TIER_REGIONAL, TIER_PROPER = 1, 2, 3, 4, 5
TIER_UNVERIFIED, TIER_FRAGMENT = 7, 8
FLAG_OFFENSIVE, FLAG_VARIANT = 1, 2

SUFFIXES = (
    "हरूलाई", "हरूसँग", "हरूको", "हरूमा", "हरूले", "हरूका", "हरूबाट", "हरू",
    "मार्फत", "सम्म", "पारि", "वारि", "साथ", "जस्तै", "जस्तो", "बारे", "पीडित", "पख", "बमोजिम", "अनुसार", "सम्बन्धी", "भन्दा", "भित्र", "बाहिर", "अगाडि", "पछि", "अघि",
    "द्वारा", "सम्म", "देखि", "सँगै", "सँग", "सित", "बाट", "तिर", "लाई", "माथि", "मुनि", "भरि",
    "को", "का", "की", "मा", "ले", "कै", "मै", "लै", "नै",
)

# Closed-class words: they may be frequent, the dominance cap is about content words.
FUNCTION_WORDS = frozenset(
    """
    म मैले मलाई मेरो मेरा मेरी हामी हामीले हामीलाई हाम्रो हाम्रा तिमी तिमीले तिमीलाई तिम्रो तिम्रा तपाईं
    तपाईंले तपाईंलाई तपाईंको ऊ उसले उसलाई उसको उनी उनले उनको उनीहरू उनीहरूले उहाँ उहाँले उहाँको यो त्यो यी
    ती यस त्यस यसको त्यसको यसले त्यसले यसलाई त्यसलाई कसैले कसले कसको के को कुन कति किन कसरी कहाँ कहिले जो जे
    जुन र तर अनि वा पनि नै त नि है न ल कि भने भनेर भन्ने भनेको किनभने त्यसैले त्यसपछि साथै छ छु छौ छौँ छन् छैन
    छैनन् छैनौ छैनौँ थियो थिए थिएन हो होइन हुन् हुँ हौ हौँ हुन्छ हुन्न हुँदैन हुनु हुने हुन भयो भएको भए भएर हुनुहुन्छ
    हुनेछ हुनुहुन्न मा ले लाई बाट सम्म देखि सँग तिर भित्र बाहिर लागि बारे बारेमा गर्न गर्छ गर्छु गरेको गर्नु गरेर एक
    एउटा दुई सबै केही धेरै अलि अझै मात्र जस्तो जस्तै यस्तो त्यस्तो कस्तो पर्छ पर्‍यो आज भोलि हिजो अहिले सधैँ बजे
    ए हजुर हजुरको हामीसँग मसँग तपाईंसँग तिमीसँग यहाँ त्यहाँ का की हरू
    """.split()
)


_IRREGULAR_PAST = {"ग": "जानु", "भ": "हुनु", "धो": "धुनु", "रो": "रुनु", "ले": "लिनु", "दे": "दिनु"}
# A second verb glued on: गरिदिनुहोस्, कुरिरहेका, बजिसकेछ.
_COMPOUND_RE = re.compile("(ि|इ)(?:रह|दि|दे|सके|सक्|हाल|राख)[\u0900-\u097f\u200d]*$")
_PERSON = "(?:ु|ौँ|ौ|न्|स्|े|िन्)?"
_VERB_ENDINGS = tuple(
    (re.compile(pattern + "$"), joins)
    for pattern, joins in (
        (r"नु(?:हुन्छ|हुन्न|भयो|भएन|भएको|भएका|भएर|भए|हुनेछ|हुन्थ्यो|होस्|होला|हुने|हुँदा|पर्छ|पर्दैन|पर्‍यो|पर्थ्यो|पर्ने|पर्ला|न)", ("",)),
        ("न(?:े|ेछ" + _PERSON + ")?", ("",)),
        ("द(?:िनँ|ैनौँ|ैनौ|ैनन्|ैन|ै|ा|िन)", ("",)),
        ("द?छ" + _PERSON, ("",)),
        ("(?:न्|ँ)छ" + _PERSON, ("",)),
        (r"(?:ेँ|ेनौँ|ेनौ|ेनन्|ेन|िनँ|ेको|ेका|ेकी|ेर|ेपछि|े|्‍?यौँ|्‍?यौ|्‍?यो)", ("्",)),
        ("(?:एँ|एनौँ|एनौ|एनन्|एन|इनँ|एको|एका|एकी|एर|एपछि|ए|यौँ|यौ|यो|ऊ)", ("", "उ")),
    )
) + ((re.compile("(?<=[\u0915-\u0939])$"), ("्",)),)


class Entry(NamedTuple):
    freq: int
    tier: int
    bits: int


def _rows(path: Path) -> Iterable[List[str]]:
    with path.open(encoding="utf-8") as handle:
        for line in handle:
            if line.strip() and not line.startswith("#"):
                yield line.rstrip("\n").split("\t")


def split_suffix(word: str) -> Tuple[str, str]:
    """The word without one glued case marker, and the marker."""
    for suffix in SUFFIXES:
        if word.endswith(suffix) and len(word) > len(suffix) + 1:
            return word[: -len(suffix)], suffix
    return word, ""


class Lexicon:
    def __init__(self, dict_dir: Path = DICT_DIR) -> None:
        nepali = dict_dir / "ne_NP"
        self.words: Dict[str, Entry] = {}
        for word, freq, flags in _rows(nepali / "akshar_ne_v1.tsv"):
            self.words[word] = Entry(int(freq), int(flags) >> 4, int(flags) & 15)
        self.aliases: Dict[str, str] = {}
        self.alias_kinds: Dict[str, str] = {}
        for row in _rows(nepali / "akshar_ne_aliases_v1.tsv"):
            self.aliases[row[0]] = row[1]
            self.alias_kinds[row[0]] = row[2] if len(row) > 2 else ""
        self.bigrams: Dict[Tuple[str, str], int] = {
            (row[0], row[1]): int(row[2]) for row in _rows(nepali / "akshar_ne_bigrams_v1.tsv")
        }
        self.english: Dict[str, int] = {}
        self.english_offensive: Set[str] = set()
        for word, freq, flags in _rows(dict_dir / "en_US" / "akshar_en_v1.tsv"):
            self.english[word.lower()] = int(freq)
            if int(flags) & FLAG_OFFENSIVE:
                self.english_offensive.add(word.lower())

    def __len__(self) -> int:
        return len(self.words)

    # --- spelling witness ---

    @functools.lru_cache(maxsize=200_000)
    def is_known(self, word: str) -> bool:
        """Listed, or a listed word with up to three regular endings."""
        for _ in range(4):
            entry = self.words.get(word)
            if entry and entry.tier != TIER_FRAGMENT:
                return True
            if self.verb_lemma(word) or ("\u200d" in word and word.replace("\u200d", "") in self.words):
                return True
            if word.endswith("ै") and word[:-1] in self.words:  # emphatic: आजै
                return True
            word, suffix = split_suffix(word)
            if not suffix:
                return False
        return False

    def verb_lemma(self, word: str) -> Optional[str]:
        """The listed infinitive a regular verb form belongs to.

        The files list common forms only, so ``उठ्नुहुनेछ`` is missing although it is right. This is
        an analysis by endings and shares nothing with the generator's conjugator.
        """
        for form in (word, word[1:] if word.startswith("न") else ""):
            if len(form) < 2:
                continue
            for pattern, joins in _VERB_ENDINGS:
                match = pattern.search(form)
                if not match or not match.start():
                    continue
                base = form[: match.start()]
                for join in joins:
                    stem = base.rstrip("ँ") if join == "" else base
                    lemma = _IRREGULAR_PAST.get(base, stem + join + "नु")
                    if lemma in self.words:
                        return lemma
            compound = _COMPOUND_RE.search(form)
            if compound and compound.start():
                base = form[: compound.start()]
                for join in ("्",) if compound.group(1) == "ि" else ("", "उ"):
                    if base + join + "नु" in self.words:
                        return base + join + "नु"
        return None

    def is_misspelling(self, word: str) -> Optional[str]:
        """The standard spelling, when the lexicon lists ``word`` only as somebody's error."""
        return None if word in self.words else self.aliases.get(word)

    def is_english(self, word: str) -> bool:
        return word.lower() in self.english

    # --- vocabulary for generation ---

    def _usable(self, word: str, tiers: Tuple[int, ...]) -> bool:
        entry = self.words.get(word)
        return bool(
            entry
            and entry.tier in tiers
            and not entry.bits & (FLAG_OFFENSIVE | FLAG_VARIANT)
            and corpus.is_valid_devanagari_word(word)
        )

    @functools.cached_property
    def nouns(self) -> List[str]:
        """Words the lexicon itself inflects like nouns, rarest first.

        The files carry no parts of speech. A lexeme that is listed with -को, -मा and -लाई is one
        that takes case, which is what the sentence frames for vocabulary need.
        """
        found = [
            w
            for w in self.words
            if len(w) >= 3
            and w not in FUNCTION_WORDS
            and self._usable(w, (TIER_COMMON, TIER_RARE))
            and not split_suffix(w)[1]
            and all(w + s in self.words for s in ("को", "मा", "लाई"))
        ]
        return sorted(found, key=lambda w: (self.words[w].freq, w))

    @functools.cached_property
    def verbs(self) -> List[str]:
        """Infinitives in -नु whose -न and -ने forms are listed too, passives left out."""
        found = [
            w
            for w in self.words
            if w.endswith("नु")
            and not w.endswith("िनु")
            and len(w) >= 4
            and self._usable(w, (TIER_COMMON, TIER_RARE, TIER_INFLECTED))
            and w[:-2] + "न" in self.words
            and w[:-2] + "ने" in self.words
        ]
        return sorted(found, key=lambda w: (self.words[w].freq, w))

    def is_rare(self, word: str) -> bool:
        entry = self.words.get(split_suffix(word)[0]) or self.words.get(word)
        return bool(entry and entry.freq <= 12)

    @staticmethod
    def conjuncts(word: str) -> int:
        return word.count("\u094d") - word.endswith("\u094d")

    @functools.cached_property
    def _sound_alikes(self) -> Dict[str, List[str]]:
        """Frequent words by a key that forgets what Roman typing forgets."""
        groups: Dict[str, List[str]] = defaultdict(list)
        for word, entry in self.words.items():
            if entry.freq >= 100 and entry.tier in (TIER_COMMON, TIER_RARE, TIER_INFLECTED) and not entry.bits & 3:
                groups[_sound_key(word)].append(word)
        return {k: sorted(v, key=lambda w: -self.words[w].freq) for k, v in groups.items() if len(v) > 1}

    def rivals(self, word: str) -> List[str]:
        """Other frequent words that people type with the same Roman letters."""
        return [w for w in self._sound_alikes.get(_sound_key(word), ()) if w != word]


_SOUND_FOLD = str.maketrans(
    {
        "ी": "ि", "ई": "इ", "ू": "ु", "ऊ": "उ", "ट": "त", "ठ": "थ", "ड": "द", "ढ": "ध", "ण": "न",
        "श": "स", "ष": "स", "व": "ब", "ँ": None, "ं": "न", "\u200d": None, "\u200c": None, "ा": None,
        "आ": "अ",
    }
)


def _sound_key(word: str) -> str:
    return word.translate(_SOUND_FOLD)


class VocabularyTracker:
    """How many sentences each content word has appeared in, with a cap on its share.

    ``max_share_pct`` bounds the share of accepted sentences that may hold one content word. Below
    ``floor`` appearances the cap does not bite: a share of the first twenty sentences says nothing.
    """

    def __init__(self, max_share_pct: float = 5.0, floor: int = 20, counts: Optional[Dict[str, int]] = None, total: int = 0):
        if not 0 < max_share_pct <= 50:
            raise ValueError("max_vocab_share_pct must be above 0 and at most 50")
        self.max_share_pct = max_share_pct
        self.floor = floor
        self.counts: Counter = Counter(counts or {})
        self.total = total

    @staticmethod
    def content_words(unicode_text: str) -> Set[str]:
        words: Set[str] = set()
        for token in corpus.re.findall(r"[\u0900-\u0963\u0970-\u097f\u200c\u200d]+", unicode_text):
            stem = token if token in FUNCTION_WORDS else split_suffix(token)[0]
            if stem not in FUNCTION_WORDS and len(stem) > 1:
                words.add(stem)
        return words

    def limit(self) -> int:
        return max(self.floor, int((self.total + 1) * self.max_share_pct / 100))

    def blocking_word(self, words: Iterable[str]) -> Optional[str]:
        limit = self.limit()
        return next((w for w in sorted(words) if self.counts[w] >= limit), None)

    def add(self, words: Iterable[str]) -> None:
        self.counts.update(words)
        self.total += 1

    def max_share(self) -> Tuple[str, float]:
        if not self.counts or not self.total:
            return "", 0.0
        word, count = self.counts.most_common(1)[0]
        return word, 100.0 * count / self.total
