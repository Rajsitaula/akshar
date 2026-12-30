#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Reproducible, license-audited dictionary pipeline for Akshar (अक्षर).

Generates verified Nepali (ne_NP, LGPL-2.1 data pack) and English (en_US,
SCOWL Permissive) dictionary assets plus provenance manifests using only
Python 3 standard library modules (zero pip dependencies).

The Nepali lexicon is assembled by ``nepali_lexicon`` (vocabulary, repairs, tiers, weights, pairs)
from the pinned MPP Hunspell files and the committed tables under ``sources/``. No weight is
written by hand here: the constants below only choose which affix rules are expanded.
"""

from __future__ import annotations

import argparse
import datetime
import hashlib
import json
import os
import re
import shutil
import sys
import unicodedata
import urllib.request
from pathlib import Path
from typing import Callable, Dict, Iterable, List, Optional, Sequence, Set, Tuple

_PIPELINE_DIR = Path(__file__).resolve().parent
if str(_PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_DIR))

import akd_compiler  # noqa: E402
import corpus_counts  # noqa: E402
import engine_forms  # noqa: E402
import recognition_tail  # noqa: E402
import roman_spellings  # noqa: E402
import lexicon_manifest  # noqa: E402
import nepali_lexicon  # noqa: E402
import orthography_repairs  # noqa: E402
import tiers  # noqa: E402
import weighting  # noqa: E402

# Flag bitmask constants shared across Akshar TSV dictionaries
FLAG_NONE = 0
FLAG_OFFENSIVE = 1 << 0  # Bit 0 (value 1): suppress from unsolicited suggestions; never censors explicit typing
FLAG_VARIANT = 1 << 1    # Bit 1 (value 2): living orthographic variant retained alongside primary standard form

# Legacy fake-vowel sequences occasionally found in older Nepali sources
FAKE_VOWEL_REPLACEMENTS: Tuple[Tuple[str, str], ...] = (
    ("अा", "आ"),
    ("अो", "ओ"),
    ("अौ", "औ"),
    ("अे", "ए"),
    ("अै", "ऐ"),
    ("एे", "ऐ"),
)

# Devanagari Unicode character classes for strict orthographic validation
DEVANAGARI_CONSONANTS: Set[int] = set(range(0x0915, 0x093A)) | set(range(0x0958, 0x0960))
DEVANAGARI_LETTERS: Set[int] = set(range(0x0904, 0x093A)) | set(range(0x0958, 0x0962))
DEVANAGARI_MATRAS: Set[int] = (
    set(range(0x093E, 0x094D))
    | {0x094E, 0x094F, 0x0955, 0x0956, 0x0957, 0x0962, 0x0963}
)
DEVANAGARI_SIGNS: Set[int] = {0x0900, 0x0901, 0x0902, 0x0903}
DEVANAGARI_HALANTA: int = 0x094D
DEVANAGARI_NUKTA: int = 0x093C
DEVANAGARI_DISALLOWED: Set[int] = set(range(0x0964, 0x0971))  # danda, digits, abbreviation sign

ENGLISH_WORD_RE = re.compile(r"^[A-Za-z][A-Za-z'-]*$")
ROMANIZED_ALIAS_RE = re.compile(r"^[A-Za-z0-9' -]+$")
SINGLE_CHAR_ENGLISH_WORDS = {"a", "A", "I"}

# Tier-1 closed-class Nepali Hunspell flags (pronouns, demonstratives, irregular verbs, adjectives)
NEPALI_CLOSED_CLASS_FLAGS: Set[str] = {
    "2", "3", "4", "5", "6", "7", "10", "11", "12", "13", "14", "16", "19",
}

# Priority Nepali suffixes authorized by ne_NP.aff for everyday roots
NEPALI_PRIORITY_SUFFIXES: Set[str] = {
    "को", "का", "की", "मा", "ले", "लाई", "बाट", "सँग", "सँगै",
    "हरू", "हरूको", "हरूका", "हरूमा", "हरूले", "हरूलाई", "हरूबाट", "हरूसँग",
    "न", "नु", "छु", "छ", "छन्", "छौ", "छौँ", "न्छु", "न्छ", "न्छन्", "न्छौ", "न्छौँ",
    "ँछु", "ँछ", "ँछन्", "ने", "एको", "एका", "एकी", "एर",
    "ेको", "ेका", "ेकी", "ेर", "यो", "ए", "दै", "ँदै",
    "थ्यो", "थे", "दैन", "ँदैन", "ैन", "ोस्", "ओस्", "ा", "ी", "ो",
}

NEPALI_FLAG1_CORE_SUFFIXES: Set[str] = {
    "न", "नु", "ने", "ेको", "ेका", "ेकी", "ेर", "छु", "छ", "छन्", "दै", "यो", "ए",
}
NEPALI_VERB89_BASE_SUFFIXES: Set[str] = {"नु", "ने"}
NEPALI_VERB89_EXTRA_SUFFIXES: Set[str] = {"एको", "ेको", "एर", "ेर", "न्छ", "ँछ"}
NEPALI_NOUN_TIER4_SUFFIXES: Tuple[str, ...] = ("हरू", "को", "मा", "ले", "लाई", "का", "बाट", "सँग")

# Provisional frequency ranking: everyday high-frequency Nepali function, conversational,
# and Akshar validation vocabulary (ranks natural Nepali at the top pending corpus calibration).
# Core everyday Nepali roots that receive full authorized priority suffix expansion from ne_NP.aff
NEPALI_CORE_EXPANSION_ROOTS: Set[str] = {
    # Everyday verbs (as stems in ne_NP.dic)
    "गर्", "हु", "जा", "आउ", "खा", "भन्", "बस्", "हेर्", "बोल्", "सुन्", "लेख्", "पढ्",
    "खेल्", "चल्", "सक्", "पाउ", "दि", "लि", "राख्", "निकाल्", "बनाउ", "पठाउ", "सोध्",
    "बताउ", "बुझ्", "सिक्", "चिन", "लाग्", "पुग्", "उठ्", "सुत्", "हिँड्", "दौड्", "कुर्",
    "खोज्", "भेट्", "किन्", "बेच्", "मिल्", "छोड्", "थाल्", "पर्", "गराउ", "देखाउ", "ल्याउ",
    "लैजा", "पकाउ", "चलाउ", "मान्", "रोक्", "खोल्", "सोच्", "चाह", "हास्", "रु", "धु", "भ",
    # Everyday nouns, pronouns, and places
    "नेपाल", "नेपाली", "काठमाडौं", "काठमाडौँ", "पोखरा", "ललितपुर", "भक्तपुर", "मान्छे", "मानिस",
    "घर", "देश", "समय", "काम", "कुरा", "जीवन", "संसार", "परिवार", "साथी", "आमा", "बुबा",
    "दाइ", "दिदी", "भाइ", "बहिनी", "छोरा", "छोरी", "बच्चा", "विद्यार्थी", "शिक्षक", "विद्यालय",
    "किताब", "पुस्तक", "भाषा", "संस्कृति", "साहित्य", "इतिहास", "सरकार", "समाचार", "प्रहरी",
    "अस्पताल", "स्वास्थ्य", "पानी", "खाना", "चिया", "बजार", "पैसा", "मोबाइल", "कम्प्युटर",
    "इन्टरनेट", "अक्षर", "शब्द", "सन्देश", "फोटो", "गीत", "खेल", "दिन", "रात", "बिहान",
    "बेलुका", "हप्ता", "महिना", "वर्ष", "सहर", "गाउँ", "बाटो", "हिमाल", "पहाड", "तराई",
    "नदी", "वन", "फूल", "रुख", "मौसम", "जिल्ला", "प्रदेश", "अधिकार", "स्वतन्त्रता", "विकास",
    "शिक्षा", "व्यापार", "कृषि", "पर्यटन", "उद्योग", "अर्थतन्त्र", "संविधान", "कानुन", "अदालत",
    "निर्वाचन", "दृष्टिकोण", "अनुभव", "विचार", "सपना", "खुसी", "दुःख", "माया", "प्रेम",
    "शान्ति", "सुरक्षा", "समस्या", "समाधान", "निर्णय", "योजना", "कार्यक्रम", "बैठक", "अवसर",
    "प्रयास", "सफलता", "परिणाम", "जानकारी", "सुविधा", "सेवा", "संस्था", "कम्पनी", "कार्यालय",
    "विभाग", "मन्त्रालय", "अध्यक्ष", "मन्त्री", "प्रधानमन्त्री", "राष्ट्रपति", "नागरिक", "जनता",
    "समाज", "समुदाय", "तपाईँ", "उहाँ", "आफू", "तिमी", "हामी", "सबै", "अर्को", "राष्ट्र", "जिम्मेवारी",
}

# Small, audited Akshar additions (CC0-1.0 / Apache-2.0 contributions merged into the LGPL-2.1
# data pack): everyday forms and honorifics absent from the 2006 MPP .dic/.aff snapshot.
# Tuple: (word, flags). The list only says that the word exists and, for the last group, that it
# is a secondary spelling; every weight comes from the corpus counts like any other entry.
NEPALI_LIVING_ESSENTIALS: Tuple[Tuple[str, int], ...] = (
    ("र", FLAG_NONE),
    ("लाई", FLAG_NONE),
    ("ऊ", FLAG_NONE),
    ("मलाई", FLAG_NONE),
    ("अरु", FLAG_NONE),
    ("कोही", FLAG_NONE),
    ("चाहिन्छ", FLAG_NONE),
    ("चाहिएन", FLAG_NONE),
    ("बीचमा", FLAG_NONE),
    ("सधैँ", FLAG_NONE),
    ("बारेमा", FLAG_NONE),
    ("नराम्रो", FLAG_NONE),
    ("सञ्चै", FLAG_NONE),
    ("कस्ती", FLAG_NONE),
    ("दस", FLAG_NONE),
    ("तपाईं", FLAG_NONE),
    ("तपाईंको", FLAG_NONE),
    ("तपाईंका", FLAG_NONE),
    ("तपाईंकी", FLAG_NONE),
    ("तपाईंलाई", FLAG_NONE),
    ("तपाईंले", FLAG_NONE),
    ("तपाईंमा", FLAG_NONE),
    ("तपाईंबाट", FLAG_NONE),
    ("तपाईंसँग", FLAG_NONE),
    ("तपाईंहरू", FLAG_NONE),
    ("तपाईंहरूको", FLAG_NONE),
    ("तपाईंहरूलाई", FLAG_NONE),
    ("गर्नुहोस्", FLAG_NONE),
    ("आउनुहोस्", FLAG_NONE),
    ("जानुहोस्", FLAG_NONE),
    ("दिनुहोस्", FLAG_NONE),
    ("लिनुहोस्", FLAG_NONE),
    ("बस्नुहोस्", FLAG_NONE),
    ("हेर्नुहोस्", FLAG_NONE),
    ("खानुहोस्", FLAG_NONE),
    ("भन्नुहोस्", FLAG_NONE),
    ("राख्नुहोस्", FLAG_NONE),
    ("पठाउनुहोस्", FLAG_NONE),
    ("लेख्नुहोस्", FLAG_NONE),
    ("पढ्नुहोस्", FLAG_NONE),
    ("सुन्नुहोस्", FLAG_NONE),
    ("बोल्नुहोस्", FLAG_NONE),
    ("खान्छ", FLAG_NONE),
    ("खान्छु", FLAG_NONE),
    ("खान्छन्", FLAG_NONE),
    ("खान्छौ", FLAG_NONE),
    ("खान्छौँ", FLAG_NONE),
    ("खाएको", FLAG_NONE),
    ("खाएका", FLAG_NONE),
    ("खाएकी", FLAG_NONE),
    ("खाएर", FLAG_NONE),
    ("खायो", FLAG_NONE),
    ("खाए", FLAG_NONE),
    ("पिउनु", FLAG_NONE),
    ("पिउने", FLAG_NONE),
    ("पिउँछ", FLAG_NONE),
    ("पिउँछु", FLAG_NONE),
    ("पिउँछन्", FLAG_NONE),
    ("पिएको", FLAG_NONE),
    ("पिएर", FLAG_NONE),
    ("पियो", FLAG_NONE),
    # Widely typed orthographic variants (FLAG_VARIANT beside the leading form)
    ("तपाई", FLAG_VARIANT),
    ("संग्रह", FLAG_VARIANT),
    ("बिचार", FLAG_VARIANT),
    ("सधैं", FLAG_VARIANT),
    ("सन्चै", FLAG_VARIANT),
    ("ठिक", FLAG_VARIANT),
    ("चाहिं", FLAG_VARIANT),
    ("बिचमा", FLAG_VARIANT),
)

# Provisional frequency weighting for everyday English words (ONLY boosts words present in SCOWL!)
ENGLISH_TOP_TIER1: Tuple[str, ...] = (
    "the", "of", "to", "and", "a", "in", "is", "it", "you", "that", "he", "was", "for", "on",
    "are", "with", "as", "i", "his", "they", "be", "at", "one", "have", "this", "from", "or",
    "had", "by", "not", "but", "what", "all", "were", "we", "when", "your", "can", "said",
    "there", "use", "an", "each", "which", "she", "do", "how", "their", "if", "will", "up",
    "other", "about", "out", "many", "then", "them", "these", "so", "some", "her", "would",
    "make", "like", "him", "into", "time", "has", "look", "two", "more", "write", "go", "see",
    "number", "no", "way", "could", "people", "my", "than", "first", "water", "been", "call",
    "who", "am", "its", "now", "find", "long", "down", "day", "did", "get", "come", "made",
    "may", "part", "over", "new", "sound", "take", "only", "little", "work", "know", "place",
    "year", "live", "me", "back", "give", "most", "very", "after", "thing", "our", "just",
    "name", "good", "sentence", "man", "think", "say", "great", "where", "help", "through",
    "much", "before", "line", "right", "too", "mean", "old", "any", "same", "tell", "boy",
    "follow", "came", "want", "show", "also", "around", "form", "three", "small", "set", "put",
    "end", "does", "another", "well", "large", "must", "big", "even", "such", "because", "turn",
    "here", "why", "ask", "went", "men", "read", "need", "land", "different", "home", "us",
    "move", "try", "kind", "hand", "picture", "again", "change", "off", "play", "spell", "air",
    "away", "animal", "house", "point", "page", "letter", "mother", "answer", "found", "study",
    "still", "learn", "should", "world", "high", "every", "near", "add", "food", "between",
    "own", "below", "country", "plant", "last", "school", "father", "keep", "tree", "never",
    "start", "city", "earth", "eye", "light", "thought", "head", "under", "story", "saw",
    "left", "don't", "few", "while", "along", "might", "close", "something", "seem", "next",
    "hard", "open", "example", "begin", "life", "always", "those", "both", "paper", "together",
    "got", "group", "often", "run", "important", "until", "children", "side", "feet", "car",
    "mile", "night", "walk", "white", "sea", "began", "grow", "took", "river", "four", "carry",
    "state", "once", "book", "hear", "stop", "without", "second", "later", "miss", "idea",
    "enough", "eat", "face", "watch", "far", "really", "almost", "let", "above", "girl",
    "sometimes", "mountain", "cut", "young", "talk", "soon", "list", "song", "being", "leave",
    "family", "it's", "i'm", "that's", "can't", "won't", "you're", "we're", "they're", "he's",
    "she's", "isn't", "aren't", "wasn't", "weren't", "didn't", "doesn't", "haven't", "hasn't",
    "wouldn't", "couldn't", "shouldn't", "what's", "there's", "here's", "who's", "let's",
    "i've", "i'll", "i'd", "you've", "you'll", "we've", "we'll", "they've", "they'll",
)

ENGLISH_TOP_TIER2: Tuple[str, ...] = (
    "hello", "hi", "hey", "bye", "goodbye", "please", "thank", "thanks", "sorry", "yes", "ok",
    "okay", "sure", "welcome", "morning", "afternoon", "evening", "today", "tomorrow",
    "yesterday", "week", "month", "years", "days", "hours", "minutes", "seconds", "monday",
    "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "january", "february",
    "march", "april", "june", "july", "august", "september", "october", "november", "december",
    "nepal", "nepali", "kathmandu", "pokhara", "himalaya", "himalayas", "everest", "english",
    "keyboard", "phone", "mobile", "message", "messages", "text", "chat", "email", "mail",
    "photo", "photos", "video", "videos", "music", "app", "apps", "internet", "online",
    "offline", "website", "search", "download", "upload", "update", "settings", "language",
    "languages", "word", "words", "typing", "type", "send", "sent", "sending", "call", "called",
    "calling", "meeting", "office", "friend", "friends", "love", "happy", "best", "better",
    "bad", "worse", "worst", "nice", "great", "awesome", "cool", "fine", "ready", "busy",
    "free", "done", "going", "coming", "making", "taking", "getting", "working", "worked",
    "works", "looking", "looked", "saying", "trying", "tried", "using", "used", "playing",
    "played", "running", "writing", "written", "reading", "seeing", "seen", "giving", "given",
    "knowing", "known", "thinking", "feeling", "felt", "wanted", "needed", "started", "asked",
    "helped", "called", "happened", "things", "people", "person", "woman", "women", "child",
    "mother", "father", "brother", "sister", "parents", "teacher", "student", "students",
    "doctor", "hospital", "police", "government", "news", "market", "money", "price", "shop",
    "buy", "bought", "sell", "sold", "pay", "paid", "coffee", "tea", "lunch", "dinner",
    "breakfast", "room", "bed", "table", "chair", "door", "window", "road", "street", "bus",
    "bike", "train", "flight", "airport", "hotel", "ticket", "weather", "rain", "sun", "cold",
    "hot", "warm", "five", "six", "seven", "eight", "nine", "ten", "hundred", "thousand",
    "million", "billion", "zero", "half", "quarter", "north", "south", "east", "west", "king",
    "queen", "ink", "nest", "wing", "wings", "hers", "mine", "yours", "ours", "theirs",
    "myself", "yourself", "himself", "herself", "itself", "ourselves", "themselves",
    "everyone", "everybody", "everything", "someone", "somebody", "anyone", "anybody",
    "anything", "nothing", "nobody", "nowhere", "somewhere", "anywhere", "everywhere",
    "already", "still", "yet", "soon", "maybe", "perhaps", "probably", "definitely",
    "actually", "really", "truly", "honestly", "basically", "especially", "finally",
    "quickly", "slowly", "easily", "carefully", "simply", "clearly", "exactly", "completely",
    "problem", "problems", "question", "questions", "solution", "plan", "project", "team",
    "company", "business", "service", "system", "data", "file", "files", "code", "open",
    "source", "privacy", "security", "free", "public", "local", "national", "international",
    "health", "education", "science", "history", "culture", "literature", "freedom",
    "peace", "truth", "hope", "dream", "dreams", "future", "past", "present", "moment",
    "reason", "result", "results", "change", "changes", "support", "share", "shared",
    "check", "checked", "checking", "wait", "waiting", "waited", "keep", "kept", "hold",
    "held", "bring", "brought", "hear", "heard", "speak", "spoke", "spoken", "understand",
    "understood", "remember", "forget", "forgot", "forgotten", "believe", "agree", "decide",
    "decided", "choose", "chose", "chosen", "create", "created", "build", "built", "learn",
    "learned", "teach", "taught", "win", "won", "lose", "lost", "sleep", "slept", "wake",
    "woke", "drive", "drove", "walk", "walked", "walking", "stay", "stayed", "staying",
    "visit", "visited", "travel", "traveled", "enjoy", "enjoyed", "thankful", "grateful",
)

# Contraction / possessive roots allowed to take SCOWL flag M ('s)
ENGLISH_ALLOWED_M_ROOTS: Set[str] = {
    "it", "that", "what", "who", "where", "when", "why", "how", "there", "here", "he", "she",
    "let", "one", "everyone", "someone", "anyone", "nobody", "today", "tomorrow", "yesterday",
    "world", "people", "country", "nepal", "year", "day", "night", "life", "man", "woman",
    "child", "friend", "family", "mother", "father", "teacher", "student", "company", "team",
}

ENGLISH_PRIORITY_SFX_FLAGS: Tuple[str, ...] = ("S", "D", "G", "R", "T", "Y", "N", "V", "B", "L", "P", "Z", "J", "H", "X")
ENGLISH_PRIORITY_PFX_FLAGS: Tuple[str, ...] = ("I", "U", "A", "E", "C", "F", "K")


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def ensure_downloaded(url: str, dest: Path, expected_sha256: Optional[str], no_download: bool) -> str:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists():
        digest = sha256_file(dest)
        if expected_sha256 is None or digest == expected_sha256:
            return digest
        if no_download:
            raise RuntimeError(
                f"Cached file {dest} SHA-256 mismatch ({digest} != {expected_sha256}) and --no-download is set"
            )
    elif no_download:
        raise RuntimeError(f"Missing cached file {dest} and --no-download is set")

    print(f"[fetch] {url} -> {dest}")
    req = urllib.request.Request(url, headers={"User-Agent": "akshar-dict-pipeline/1.0"})
    tmp = dest.with_suffix(dest.suffix + ".tmp")
    with urllib.request.urlopen(req, timeout=60) as resp, tmp.open("wb") as out:
        shutil.copyfileobj(resp, out)
    tmp.replace(dest)

    digest = sha256_file(dest)
    if expected_sha256 and digest != expected_sha256:
        raise RuntimeError(
            f"SHA-256 mismatch for {url}: got {digest}, expected {expected_sha256}"
        )
    return digest


def normalize_nepali_word(word: str) -> str:
    w = word.replace("\ufeff", "").strip()
    w = unicodedata.normalize("NFC", w)
    for bad, good in FAKE_VOWEL_REPLACEMENTS:
        if bad in w:
            w = w.replace(bad, good)
    # Replace ASCII colon used as Devanagari visarga inside Nepali words
    if ":" in w:
        w = w.replace(":", "ः")
    # Strip stray leading/trailing ZWJ/ZWNJ, then every joiner the engine removes before a lookup.
    # Only the ZWJ of the eyelash (र्‍) is part of a key; a key with any other joiner is unreachable.
    w = w.strip("\u200c\u200d")
    return orthography_repairs.lookup_form(w)


def is_valid_devanagari_word(word: str) -> bool:
    if not word:
        return False
    has_letter = False
    prev: Optional[int] = None
    last_idx = len(word) - 1
    for i, ch in enumerate(word):
        cp = ord(ch)
        if cp in (0x200C, 0x200D):
            if i == 0 or i == last_idx:
                return False
            prev = cp
            continue
        if not (0x0900 <= cp <= 0x097F) or cp in DEVANAGARI_DISALLOWED:
            return False
        if cp in DEVANAGARI_LETTERS:
            has_letter = True
        if i == 0 and (
            cp in DEVANAGARI_MATRAS
            or cp in DEVANAGARI_SIGNS
            or cp in (DEVANAGARI_HALANTA, DEVANAGARI_NUKTA)
        ):
            return False
        if cp in DEVANAGARI_MATRAS:
            if prev not in DEVANAGARI_CONSONANTS and prev != DEVANAGARI_NUKTA:
                return False
        elif cp == DEVANAGARI_HALANTA:
            if prev not in DEVANAGARI_CONSONANTS and prev != DEVANAGARI_NUKTA:
                return False
        elif cp == DEVANAGARI_NUKTA:
            if prev not in DEVANAGARI_CONSONANTS:
                return False
        prev = cp
    return has_letter


def parse_hunspell_aff(path: Path) -> Tuple[Dict[str, List[Tuple[str, str, str]]], Dict[str, List[Tuple[str, str, str]]]]:
    pfx: Dict[str, List[Tuple[str, str, str]]] = {}
    sfx: Dict[str, List[Tuple[str, str, str]]] = {}
    with path.open("r", encoding="utf-8") as f:
        for raw_line in f:
            line = raw_line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split()
            if len(parts) < 5 or parts[0] not in ("PFX", "SFX"):
                continue
            kind, flag, strip_str, add_str, cond = parts[0], parts[1], parts[2], parts[3], parts[4]
            if strip_str in ("Y", "N") and add_str.isdigit():
                continue
            strip_clean = "" if strip_str == "0" else strip_str
            add_base = add_str.split("/")[0]
            add_clean = "" if add_base == "0" else add_base
            target = pfx if kind == "PFX" else sfx
            target.setdefault(flag, []).append((strip_clean, add_clean, cond))
    return pfx, sfx


def apply_sfx_rule(root: str, strip_str: str, add_str: str, cond: str) -> Optional[str]:
    if cond != "." and not re.search(cond + "$", root):
        return None
    if strip_str and not root.endswith(strip_str):
        return None
    stem = root[: -len(strip_str)] if strip_str else root
    return stem + add_str


def apply_pfx_rule(root: str, strip_str: str, add_str: str, cond: str) -> Optional[str]:
    if cond != "." and not re.search("^" + cond, root):
        return None
    if strip_str and not root.startswith(strip_str):
        return None
    stem = root[len(strip_str) :] if strip_str else root
    return add_str + stem


def clamp_freq(freq: int) -> int:
    return max(1, min(255, int(freq)))


def load_blocklist(paths: Sequence[Path]) -> Set[str]:
    blocked: Set[str] = set()
    for p in paths:
        with p.open("r", encoding="utf-8") as f:
            for raw in f:
                s = raw.replace("\ufeff", "").strip()
                if not s or s.startswith("#"):
                    continue
                token = s.split("\t")[0].strip()
                if not token:
                    continue
                blocked.add(unicodedata.normalize("NFC", token))
                blocked.add(token.lower())
    return blocked


def load_extra_nepali(paths: Sequence[Path]) -> List[Tuple[str, Optional[int], int]]:
    """Loads custom Nepali .tsv (word[\\tfreq[\\tflags]]) or .txt (word per line) entries."""
    items: List[Tuple[str, Optional[int], int]] = []
    for p in paths:
        is_tsv = p.suffix.lower() == ".tsv"
        with p.open("r", encoding="utf-8") as f:
            for raw in f:
                s = raw.replace("\ufeff", "").strip()
                if not s or s.startswith("#"):
                    continue
                if is_tsv or "\t" in s:
                    cols = s.split("\t")
                    word = normalize_nepali_word(cols[0])
                    freq: Optional[int] = None
                    flags = FLAG_NONE
                    if len(cols) >= 2 and cols[1].strip():
                        freq = clamp_freq(int(cols[1].strip()))
                    if len(cols) >= 3 and cols[2].strip():
                        flags = int(cols[2].strip())
                else:
                    word = normalize_nepali_word(s)
                    freq = None
                    flags = FLAG_NONE
                if is_valid_devanagari_word(word):
                    items.append((word, freq, flags))
    return items


# The header names no licence for the file: its parts keep the licences of their sources, and the
# record next to the file (PROVENANCE.json) states them source by source (owner decision of 2026-12-25).
NEPALI_LICENCE_FIELDS = "license=per-source record=PROVENANCE.json"
NEPALI_TSV_HEADER = "# akshar-dict-v1 locale=ne-NP " + NEPALI_LICENCE_FIELDS
NEPALI_PAIRS_HEADER = "# akshar-bigrams-v1 locale=ne-NP " + NEPALI_LICENCE_FIELDS
NEPALI_TRIGRAMS_HEADER = "# akshar-trigrams-v1 locale=ne-NP " + NEPALI_LICENCE_FIELDS
NEPALI_ROMANIZED_HEADER = "# akshar-romanized-v1 locale=ne-NP " + NEPALI_LICENCE_FIELDS
NEPALI_PAIRS_FILE = "akshar_ne_bigrams_v1.tsv"
NEPALI_ALIASES_FILE = "akshar_ne_aliases_v1.tsv"
NEPALI_ROMAN_FILE = "akshar_ne_roman_v1.tsv"
NEPALI_CONFIGURATIONS = ("base", "base+open-sa", "experimental")
# Size of the vocabulary taken from the base dictionary and its affix rules before admissions.
DEFAULT_MAX_NEPALI = 50000
PACKS_DIR = _PIPELINE_DIR / "sources" / "packs"
OFFENSIVE_LIST = _PIPELINE_DIR / "sources" / "akshar" / "offensive_ne.txt"
ENGINE_FORMS_TABLE = _PIPELINE_DIR / "sources" / "akshar" / engine_forms.TABLE_FILE
KOTLIN_LISTS_DIR = (
    _PIPELINE_DIR.parent.parent / "core" / "nepali-linguistics" / "src" / "commonMain" / "kotlin" / "org" / "akshar" / "linguistics"
)


def nepali_evidence_groups(
    configuration: str, packs_dir: Path, internal_dir: Optional[Path]
) -> Tuple[nepali_lexicon.EvidenceGroup, ...]:
    """The count tables a configuration reads: one group per pack, plus the internal work folder
    for the experimental configuration. The base pack is always first."""
    spec = json.loads((packs_dir / corpus_counts.CORPORA_FILE).read_text(encoding="utf-8"))
    wanted = spec["configurations"][configuration]
    groups: List[nepali_lexicon.EvidenceGroup] = []
    for pack in wanted["packs"]:
        ids = tuple(str(c["id"]) for c in spec["corpora"] if c["class"] != "internal" and c["pack"] == pack)
        legacy = tuple(t for t in spec.get("legacy_tables", ()) if t["pack"] == pack)
        groups.append(nepali_lexicon.EvidenceGroup(pack, packs_dir / pack, ids, legacy))
    if wanted.get("internal"):
        if internal_dir is None:
            raise SystemExit("the experimental configuration needs --internal-dir (tables outside the repository)")
        manifest = corpus_counts.load_manifest(internal_dir / corpus_counts.MANIFEST_FILE)["corpora"]
        groups.append(nepali_lexicon.EvidenceGroup("internal", internal_dir, tuple(manifest), ()))  # type: ignore[arg-type]
    return tuple(groups)


MIXTURE_FILE = "mixture.json"


def committed_mixture_shares(configuration: str, packs_dir: Path) -> Optional[Dict[str, float]]:
    """The shares recorded in ``<packs>/mixture.json`` for a configuration, or None."""
    path = packs_dir / MIXTURE_FILE
    if not path.is_file():
        return None
    record = json.loads(path.read_text(encoding="utf-8")).get("configurations", {}).get(configuration)
    return {str(g): float(v) for g, v in record["shares"].items()} if record else None


def development_counts(prepared_dir: Path, corpus_ids: Sequence[str]) -> Dict[str, Dict[str, int]]:
    """Word counts of ``dev.txt`` of each named corpus under a folder of prepared corpora."""
    normalizer = corpus_counts.TokenNormalizer()
    out: Dict[str, Dict[str, int]] = {}
    for corpus_id in corpus_ids:
        dev_path = prepared_dir / corpus_id / "dev.txt"
        if not dev_path.is_file():
            continue
        counts: Dict[str, int] = {}
        with dev_path.open("r", encoding="utf-8") as fh:
            for line in fh:
                for token in line.split():
                    word = normalizer(token)
                    if word:
                        counts[word] = counts.get(word, 0) + 1
        out[corpus_id] = counts
    return out


def nepali_build_inputs(
    dic_path: Path,
    aff_path: Path,
    max_words: int,
    extra_paths: Sequence[Path],
    blocklist: Set[str],
    configuration: str = "base",
    packs_dir: Path = PACKS_DIR,
    internal_dir: Optional[Path] = None,
    shares: Optional[Dict[str, float]] = None,
    extra_admitted: Sequence[Path] = (),
    with_names_pack: bool = False,
    kotlin_lists_dir: Path = KOTLIN_LISTS_DIR,
    fit_mixture_on: Optional[Path] = None,
    engine_forms_table: Path = ENGINE_FORMS_TABLE,
) -> nepali_lexicon.BuildInputs:
    """Collects every input of the Nepali lexicon build. Nothing outside the repository is read
    except the two pinned Hunspell files and, for the experimental configuration, the folders
    given on the command line."""
    _, sfx_rules = parse_hunspell_aff(aff_path)
    dic_lines = dic_path.read_text(encoding="utf-8").splitlines()
    groups = nepali_evidence_groups(configuration, packs_dir, internal_dir)
    admitted: Dict[str, Tuple[str, str]] = {}
    for group in groups:
        for name in lexicon_manifest.ADMITTED_LISTS:
            admitted.update(nepali_lexicon.read_admitted_words(packs_dir / group.name / name))
    for path in extra_admitted:
        admitted.update(nepali_lexicon.read_admitted_words(path))
    offensive = set(nepali_lexicon.load_offensive_list(OFFENSIVE_LIST))
    offensive.update(w for w in (orthography_repairs.lexicon_form(b) for b in blocklist) if is_valid_devanagari_word(w))
    expansion = nepali_lexicon.LegacyExpansion(
        closed_class_flags=frozenset(NEPALI_CLOSED_CLASS_FLAGS),
        priority_suffixes=frozenset(NEPALI_PRIORITY_SUFFIXES),
        flag1_core_suffixes=frozenset(NEPALI_FLAG1_CORE_SUFFIXES),
        verb89_base_suffixes=frozenset(NEPALI_VERB89_BASE_SUFFIXES),
        verb89_extra_suffixes=frozenset(NEPALI_VERB89_EXTRA_SUFFIXES),
        noun_tier4_suffixes=tuple(NEPALI_NOUN_TIER4_SUFFIXES),
        core_roots=frozenset(NEPALI_CORE_EXPANSION_ROOTS),
        max_words=max_words,
    )
    names_path = packs_dir / "names" / "names.tsv.gz"
    development = None
    if fit_mixture_on is not None:
        development = development_counts(fit_mixture_on, [cid for group in groups for cid in group.corpus_ids])
    elif shares is None:
        shares = committed_mixture_shares(configuration, packs_dir)
    return nepali_lexicon.BuildInputs(
        dic_lines=dic_lines,
        sfx_rules=sfx_rules,
        essentials=NEPALI_LIVING_ESSENTIALS,
        expansion=expansion,
        kotlin_words=nepali_lexicon.read_kotlin_word_lists(kotlin_lists_dir) if kotlin_lists_dir.is_dir() else {},
        groups=groups,
        shares=shares,
        admitted=admitted,
        names_path=names_path if names_path.is_file() else None,
        offensive=frozenset(offensive),
        extra_words=tuple((w, fl) for w, _freq, fl in load_extra_nepali(extra_paths)),
        name_words_as_entries=with_names_pack,
        development=development,
        engine_forms=engine_forms.read_table(engine_forms_table),
    )


def nepali_tsv_rows(build: nepali_lexicon.LexiconBuild) -> List[Tuple[str, int, int]]:
    """``(word, weight on the 1..255 file scale, flags)`` sorted as the TSV format requires."""
    rows = [(e.word, weighting.quantize_to_tsv(e.weight), e.flags) for e in build.entries.values()]
    rows.sort(key=lambda item: (-item[1], item[0]))
    return rows


def nepali_pair_rows(build: nepali_lexicon.LexiconBuild, extra: Sequence[Tuple[str, str, int]] = ()) -> List[Tuple[str, str, int]]:
    merged: Dict[Tuple[str, str], int] = {}
    for head, targets in build.pairs.items():
        for target, weight in targets.items():
            merged[(head, target)] = weight
    for w1, w2, weight in extra:
        # A pair given on the command line is kept only between two entries of this build.
        w1, w2 = orthography_repairs.lexicon_form(w1), orthography_repairs.lexicon_form(w2)
        if w1 not in build.entries or w2 not in build.entries:
            continue
        weight = max(1, min(nepali_lexicon.PAIR_MAX_WEIGHT, weight))
        if weight > merged.get((w1, w2), 0):
            merged[(w1, w2)] = weight
    rows = [(a, b, w) for (a, b), w in merged.items()]
    rows.sort(key=lambda item: (-item[2], item[0], item[1]))
    return rows


def write_review_lists(build: nepali_lexicon.LexiconBuild, report_dir: Path) -> None:
    """Build-side tables for people (never shipped): the per-entry provenance and the review lists."""
    import gzip

    report_dir.mkdir(parents=True, exist_ok=True)
    per_corpus = build.evidence.per_corpus
    with (report_dir / "entries.tsv.gz").open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=6, mtime=0) as gz:
            gz.write("word\tweight\ttier\tflags\trule\tsources\tcount\tgroups\tform_of\tper_corpus\n".encode("utf-8"))
            for word in sorted(build.entries):
                e = build.entries[word]
                counts = ";".join(f"{k}={v}" for k, v in sorted(per_corpus(word).items()))
                gz.write(
                    f"{e.word}\t{e.weight}\t{tiers.TIER_NAMES[e.tier]}\t{e.flags}\t{e.rule}\t{','.join(e.sources)}"
                    f"\t{e.count}\t{e.groups}\t{e.root}\t{counts}\n".encode("utf-8")
                )
    for name, rows in sorted(build.review.items()):
        with (report_dir / f"{name}.tsv").open("w", encoding="utf-8", newline="\n") as f:
            for row in rows:
                f.write("\t".join(row) + "\n")
    write_json_pretty(report_dir / "build_stats.json", build.stats)


def read_nepali_tsv(path: Path) -> Dict[str, Tuple[int, int]]:
    """word -> (weight on the 1..1000 scale exactly as the Kotlin loader scales it, flags)."""
    entries: Dict[str, Tuple[int, int]] = {}
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            if line.startswith("#"):
                continue
            word, freq, flags = line.rstrip("\n").split("\t")
            entries[word] = (akd_compiler.scale_tsv_frequency(int(freq), akd_compiler.AKSHAR_DICT_V1_SCALE_MAX), int(flags))
    return entries


def read_nepali_pairs(path: Path) -> Dict[str, Dict[str, int]]:
    table: Dict[str, Dict[str, int]] = {}
    if not path.is_file():
        return table
    with path.open("r", encoding="utf-8") as f:
        for line in f:
            if line.startswith("#"):
                continue
            w1, w2, weight = line.rstrip("\n").split("\t")
            table.setdefault(w1, {})[w2] = int(weight)
    return table


def build_english_dictionary(
    dic_path: Path,
    aff_path: Path,
    max_words: int,
    blocklist: Set[str],
) -> Tuple[List[Tuple[str, int, int]], Dict[str, int], Dict[str, int]]:
    pfx_rules, sfx_rules = parse_hunspell_aff(aff_path)

    # 1. Parse en_US.dic (merging flags per exact case form, tracking NOSUGGEST '!')
    raw_entries: List[Tuple[str, str, bool]] = []
    raw_dic_entries = 0
    rejected_dic_entries = 0
    with dic_path.open("r", encoding="utf-8") as f:
        lines = f.read().splitlines()

    for raw_line in lines[1:]:
        s = raw_line.replace("\ufeff", "").strip()
        if not s:
            continue
        raw_dic_entries += 1
        token = s.split()[0]
        if "/" in token:
            root, flags = token.split("/", 1)
        else:
            root, flags = token, ""
        # Skip ONLYINCOMPOUND ('c') entries and non-alphabetic entries (e.g. 0th, 1st)
        if "c" in flags or not ENGLISH_WORD_RE.match(root):
            rejected_dic_entries += 1
            continue
        is_nosuggest = "!" in flags
        raw_entries.append((root, flags, is_nosuggest))

    # Case-insensitive map: lower_key -> [display_word, freq, flags, is_root]
    # Prefer lowercase display whenever a lowercase form exists; preserve proper-case otherwise.
    lexicon: Dict[str, List[object]] = {}

    def upsert(word: str, freq: int, flags: int, is_root: bool) -> bool:
        key = word.lower()
        freq = clamp_freq(freq)
        if key in lexicon:
            cur_disp, cur_freq, cur_flags, cur_root = lexicon[key]
            # Prefer lowercase display over capitalized if lowercase is seen (except pronoun 'I' and I'm/I've/I'll/I'd)
            if key not in ("i", "i'm", "i've", "i'll", "i'd") and word == key and cur_disp != key:
                lexicon[key][0] = word
            if freq > int(cur_freq):
                lexicon[key][1] = freq
            lexicon[key][2] = int(cur_flags) | flags
            lexicon[key][3] = bool(cur_root) or is_root
            return False
        display = word
        if key in ("i", "i'm", "i've", "i'll", "i'd"):
            display = "I" + key[1:]
        lexicon[key] = [display, freq, flags, is_root]
        return True

    # Seed all valid SCOWL roots (skipping bare 1-char Hunspell munch stems other than a/I)
    for root, _flags, is_nosuggest in raw_entries:
        if len(root) == 1 and root not in SINGLE_CHAR_ENGLISH_WORDS:
            continue
        fl = FLAG_OFFENSIVE if is_nosuggest else FLAG_NONE
        if len(root) <= 5:
            base_freq = 148
        elif len(root) <= 8:
            base_freq = 140
        elif len(root) <= 12:
            base_freq = 132
        else:
            base_freq = 124
        # Slight penalty for proper-only / hyphenated entries unless boosted later
        if root[0].isupper() and root not in ("I", "I'm", "I've", "I'll", "I'd"):
            base_freq -= 4
        if "-" in root:
            base_freq -= 4
        upsert(root, base_freq, fl, is_root=True)

    root_count = len(lexicon)

    # 2. Expand SCOWL en_US.aff rules into candidate pool
    # Key: lower -> (display, priority_score, flags)
    top_wanted = set(ENGLISH_TOP_TIER1) | set(ENGLISH_TOP_TIER2)
    expanded_candidates: Dict[str, Tuple[str, int, int]] = {}

    def record_expanded(word: str, prio: int, fl: int) -> None:
        if not ENGLISH_WORD_RE.match(word):
            return
        key = word.lower()
        if key in lexicon:
            # Prefer lowercase display when an inflected lowercase form collides with an acronym/symbol root (e.g. As->as, US->us)
            if key not in ("i", "i'm", "i've", "i'll", "i'd") and word == key and lexicon[key][0] != key:
                lexicon[key][0] = word
            # Propagate offensive flag if derived from NOSUGGEST root
            if fl:
                lexicon[key][2] = int(lexicon[key][2]) | fl
            return
        cur = expanded_candidates.get(key)
        if cur is None:
            disp = ("I" + key[1:]) if key in ("i", "i'm", "i've", "i'll", "i'd") else word
            expanded_candidates[key] = (disp, prio, fl)
        else:
            cur_disp, cur_prio, cur_fl = cur
            disp = word if (word == key and cur_disp != key) else cur_disp
            expanded_candidates[key] = (disp, max(cur_prio, prio), cur_fl | fl)

    for root, flags, is_nosuggest in raw_entries:
        fl_bits = FLAG_OFFENSIVE if is_nosuggest else FLAG_NONE
        r_low = root.lower()
        is_munch_short = len(root) <= 2

        for fch in flags:
            if fch in sfx_rules:
                if fch == "M" and r_low not in ENGLISH_ALLOWED_M_ROOTS:
                    continue
                for strip_s, add_s, cond in sfx_rules[fch]:
                    cand = apply_sfx_rule(root, strip_s, add_s, cond)
                    if cand is None or not ENGLISH_WORD_RE.match(cand):
                        continue
                    c_low = cand.lower()
                    if c_low in top_wanted:
                        prio = 185
                    elif is_munch_short:
                        prio = 160
                    elif fch in ("S", "D", "G"):
                        prio = 142 - min(20, len(cand))
                    elif fch in ("R", "T", "Y"):
                        prio = 134 - min(20, len(cand))
                    else:
                        prio = 122 - min(15, len(cand))
                    record_expanded(cand, prio, fl_bits)
            elif fch in pfx_rules:
                for strip_s, add_s, cond in pfx_rules[fch]:
                    cand = apply_pfx_rule(root, strip_s, add_s, cond)
                    if cand is None or not ENGLISH_WORD_RE.match(cand):
                        continue
                    c_low = cand.lower()
                    if c_low in top_wanted:
                        prio = 185
                    elif is_munch_short:
                        prio = 158
                    else:
                        prio = 128 - min(18, len(cand))
                    record_expanded(cand, prio, fl_bits)

    # Select top SCOWL-expanded inflections up to max_words deterministically
    remaining_budget = max(0, max_words - len(lexicon))
    ranked_expanded = sorted(
        expanded_candidates.items(),
        key=lambda kv: (-kv[1][1], len(kv[0]), kv[0]),
    )
    affix_added = 0
    for _key, (disp, prio, fl_bits) in ranked_expanded[:remaining_budget]:
        if upsert(disp, min(145, prio), fl_bits, is_root=False):
            affix_added += 1

    # 3. Boost everyday high-frequency English words (strictly words present in SCOWL!)
    for idx, word in enumerate(ENGLISH_TOP_TIER1):
        key = word.lower()
        if key in lexicon:
            # 255 down to 220 across Tier 1
            score = max(220, 255 - (idx // 8))
            lexicon[key][1] = max(int(lexicon[key][1]), score)

    for idx, word in enumerate(ENGLISH_TOP_TIER2):
        key = word.lower()
        if key in lexicon:
            # 218 down to 180 across Tier 2
            score = max(180, 218 - (idx // 8))
            lexicon[key][1] = max(int(lexicon[key][1]), score)

    # 4. Apply optional --blocklist (bit 1 = FLAG_OFFENSIVE)
    flagged_offensive = 0
    for key, meta in lexicon.items():
        if key in blocklist or str(meta[0]) in blocklist:
            meta[2] = int(meta[2]) | FLAG_OFFENSIVE
        if int(meta[2]) & FLAG_OFFENSIVE:
            flagged_offensive += 1

    rows: List[Tuple[str, int, int]] = [
        (str(meta[0]), int(meta[1]), int(meta[2]))
        for meta in lexicon.values()
    ]
    rows.sort(key=lambda item: (-item[1], item[0]))

    # Legacy FlorisBoard LatinLanguageProvider data.json map: lowercase keys, 1..255 int freq,
    # excluding NOSUGGEST/offensive flagged words since Map<String, Int> has no flags column.
    data_json_map: Dict[str, int] = {}
    for disp, freq, fl_bits in rows:
        if fl_bits & FLAG_OFFENSIVE:
            continue
        low = disp.lower()
        if low not in data_json_map:
            data_json_map[low] = freq

    stats = {
        "raw_dic_entries": raw_dic_entries,
        "rejected_dic_entries": rejected_dic_entries,
        "unique_valid_roots": root_count,
        "affix_expanded_words": affix_added,
        "flagged_offensive_words": flagged_offensive,
        "total_words": len(rows),
        "data_json_words": len(data_json_map),
    }
    return rows, data_json_map, stats


def build_nepali_bigrams(paths: Sequence[Path]) -> List[Tuple[str, str, int]]:
    merged: Dict[Tuple[str, str], int] = {}
    for p in paths:
        with p.open("r", encoding="utf-8") as f:
            for raw in f:
                s = raw.replace("\ufeff", "").strip()
                if not s or s.startswith("#"):
                    continue
                cols = s.split("\t")
                if len(cols) < 3:
                    continue
                w1 = normalize_nepali_word(cols[0])
                w2 = normalize_nepali_word(cols[1])
                if not (is_valid_devanagari_word(w1) and is_valid_devanagari_word(w2)):
                    continue
                freq = clamp_freq(int(cols[2].strip()))
                key = (w1, w2)
                if key not in merged or freq > merged[key]:
                    merged[key] = freq
    rows = [(k[0], k[1], v) for k, v in merged.items()]
    rows.sort(key=lambda item: (-item[2], item[0], item[1]))
    return rows


def build_nepali_trigrams(paths: Sequence[Path]) -> List[Tuple[str, str, str, int]]:
    """Loads optional Nepali trigrams (prev_prev\\tprev\\tnext\\tweight), deduplicating deterministically."""
    merged: Dict[Tuple[str, str, str], int] = {}
    for p in paths:
        with p.open("r", encoding="utf-8") as f:
            for raw in f:
                s = raw.replace("\ufeff", "").strip()
                if not s or s.startswith("#"):
                    continue
                cols = s.split("\t")
                if len(cols) < 4:
                    continue
                w1 = normalize_nepali_word(cols[0])
                w2 = normalize_nepali_word(cols[1])
                w3 = normalize_nepali_word(cols[2])
                if not (
                    is_valid_devanagari_word(w1)
                    and is_valid_devanagari_word(w2)
                    and is_valid_devanagari_word(w3)
                ):
                    continue
                weight = clamp_freq(int(cols[3].strip()))
                key = (w1, w2, w3)
                if key not in merged or weight > merged[key]:
                    merged[key] = weight
    rows = [(k[0], k[1], k[2], v) for k, v in merged.items()]
    rows.sort(key=lambda item: (-item[3], item[0], item[1], item[2]))
    return rows


def build_nepali_romanized(paths: Sequence[Path]) -> List[Tuple[str, int, List[str]]]:
    """Loads optional Nepali Romanized alias files (akshar_romanized_v1.tsv or 2-col TSV).

    Supported row layouts:
      - 3 columns: nepali_word<TAB>frequency<TAB>alias1,alias2,... (akshar-romanized-v1)
      - 2 columns: nepali_word<TAB>alias1|alias2|alias3 (comma/pipe/semicolon delimited; default freq=128)
    """
    merged: Dict[str, Tuple[int, Set[str]]] = {}
    for p in paths:
        with p.open("r", encoding="utf-8") as f:
            for raw in f:
                s = raw.replace("\ufeff", "").strip()
                if not s or s.startswith("#"):
                    continue
                cols = s.split("\t")
                if len(cols) < 2:
                    continue
                word = normalize_nepali_word(cols[0])
                if not is_valid_devanagari_word(word):
                    continue
                if len(cols) >= 3 and cols[1].strip().isdigit():
                    freq = clamp_freq(int(cols[1].strip()))
                    raw_aliases = cols[2]
                else:
                    freq = 128
                    raw_aliases = cols[1]
                    if len(cols) >= 3 and cols[2].strip().isdigit():
                        freq = clamp_freq(int(cols[2].strip()))
                aliases: Set[str] = set()
                for tok in re.split(r"[,|;]", raw_aliases):
                    a = tok.strip().lower()
                    if a and ROMANIZED_ALIAS_RE.match(a):
                        aliases.add(a)
                if not aliases:
                    continue
                if word in merged:
                    prev_freq, prev_aliases = merged[word]
                    merged[word] = (max(prev_freq, freq), prev_aliases | aliases)
                else:
                    merged[word] = (freq, aliases)
    rows = [(w, meta[0], sorted(meta[1])) for w, meta in merged.items()]
    rows.sort(key=lambda item: (-item[1], item[0]))
    return rows


def write_tsv(path: Path, header: str, rows: Iterable[Tuple[str, int, int]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as f:
        f.write(header + "\n")
        for word, freq, flags in rows:
            f.write(f"{word}\t{freq}\t{flags}\n")


def write_bigram_tsv(path: Path, header: str, rows: Iterable[Tuple[str, str, int]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as f:
        f.write(header + "\n")
        for w1, w2, freq in rows:
            f.write(f"{w1}\t{w2}\t{freq}\n")


def write_trigram_tsv(path: Path, header: str, rows: Iterable[Tuple[str, str, str, int]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as f:
        f.write(header + "\n")
        for w1, w2, w3, weight in rows:
            f.write(f"{w1}\t{w2}\t{w3}\t{weight}\n")


def write_romanized_tsv(path: Path, header: str, rows: Iterable[Tuple[str, int, Sequence[str]]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as f:
        f.write(header + "\n")
        for word, freq, aliases in rows:
            f.write(f"{word}\t{freq}\t{','.join(aliases)}\n")


def write_json_pretty(path: Path, obj: object) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as f:
        json.dump(obj, f, indent=2, ensure_ascii=False)
        f.write("\n")


def write_data_json_compact(path: Path, data_map: Dict[str, int]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as f:
        json.dump(data_map, f, ensure_ascii=False, separators=(",", ":"))
        f.write("\n")


def verify_outputs(output_dir: Path) -> int:
    errors: List[str] = []

    for locale, tsv_name, expected_header, required_extras in (
        (
            "ne_NP",
            "akshar_ne_v1.tsv",
            NEPALI_TSV_HEADER,
            ["README_ne_NP.txt", "LICENSE_LGPL-2.1.txt"],
        ),
        (
            "en_US",
            "akshar_en_v1.tsv",
            "# akshar-dict-v1 locale=en-US license=SCOWL-Permissive",
            ["README_en_US.txt"],
        ),
    ):
        locale_dir = output_dir / locale
        prov_path = locale_dir / "PROVENANCE.json"
        if not prov_path.exists():
            errors.append(f"Missing {prov_path}")
            continue

        prov = json.loads(prov_path.read_text(encoding="utf-8"))
        outputs_meta = prov.get("outputs", {})
        if not outputs_meta:
            errors.append(f"{prov_path} missing 'outputs' checksum table")

        for rel_key, meta in outputs_meta.items():
            # Relative keys may point to sibling data.json via ../data.json
            target = (locale_dir / rel_key).resolve()
            if not target.exists():
                errors.append(f"Missing output referenced in {prov_path}: {target}")
                continue
            actual_sha = sha256_file(target)
            expected_sha = meta.get("sha256")
            if actual_sha != expected_sha:
                errors.append(
                    f"SHA-256 mismatch for {target}: actual={actual_sha}, provenance={expected_sha}"
                )

        for extra_name in required_extras:
            if not (locale_dir / extra_name).exists():
                errors.append(f"Missing required license/attribution file: {locale_dir / extra_name}")

        tsv_path = locale_dir / tsv_name
        if tsv_path.exists():
            with tsv_path.open("r", encoding="utf-8") as f:
                header = f.readline().rstrip("\n")
                if header != expected_header:
                    errors.append(f"Header mismatch in {tsv_path}: {header!r} != {expected_header!r}")
                prev_sort_key: Optional[Tuple[int, str]] = None
                seen: Set[str] = set()
                for lineno, line in enumerate(f, start=2):
                    line = line.rstrip("\n")
                    parts = line.split("\t")
                    if len(parts) != 3:
                        errors.append(f"{tsv_path}:{lineno}: expected 3 columns, got {len(parts)}")
                        break
                    w, freq_s, flags_s = parts
                    freq = int(freq_s)
                    flags = int(flags_s)
                    if not (1 <= freq <= 255) or flags < 0:
                        errors.append(f"{tsv_path}:{lineno}: invalid freq/flags ({freq}, {flags})")
                        break
                    if w in seen:
                        errors.append(f"{tsv_path}:{lineno}: duplicate entry {w!r}")
                        break
                    seen.add(w)
                    sort_key = (-freq, w)
                    if prev_sort_key is not None and sort_key < prev_sort_key:
                        errors.append(f"{tsv_path}:{lineno}: unsorted entry {w!r}")
                        break
                    prev_sort_key = sort_key
                    if locale == "ne_NP":
                        if w != unicodedata.normalize("NFC", w) or not is_valid_devanagari_word(w):
                            errors.append(f"{tsv_path}:{lineno}: invalid Devanagari/NFC word {w!r}")
                            break
                        flag_fault = tiers.check_flags(flags)
                        if flag_fault is None and tiers.tier_of(flags) == tiers.TIER_UNCLASSIFIED:
                            flag_fault = "entry without a tier"
                        if flag_fault is not None:
                            errors.append(f"{tsv_path}:{lineno}: {w!r}: {flag_fault}")
                            break
                    elif locale == "en_US":
                        if not ENGLISH_WORD_RE.match(w):
                            errors.append(f"{tsv_path}:{lineno}: invalid English word {w!r}")
                            break

        if locale == "ne_NP":
            rom_path = locale_dir / "akshar_ne_romanized_v1.tsv"
            if rom_path.exists():
                with rom_path.open("r", encoding="utf-8") as f:
                    r_hdr = f.readline().rstrip("\n")
                    if not r_hdr.startswith("# akshar-romanized-v1 "):
                        errors.append(f"Header mismatch in {rom_path}: {r_hdr!r}")
                    r_prev: Optional[Tuple[int, str]] = None
                    r_seen: Set[str] = set()
                    for lineno, line in enumerate(f, start=2):
                        parts = line.rstrip("\n").split("\t")
                        if len(parts) != 3:
                            errors.append(f"{rom_path}:{lineno}: expected 3 columns, got {len(parts)}")
                            break
                        w, freq_s, aliases_s = parts
                        freq = int(freq_s)
                        if not (1 <= freq <= 255) or w != unicodedata.normalize("NFC", w) or not is_valid_devanagari_word(w):
                            errors.append(f"{rom_path}:{lineno}: invalid word or frequency ({w!r}, {freq})")
                            break
                        if not aliases_s or any(not ROMANIZED_ALIAS_RE.match(a) for a in aliases_s.split(",")):
                            errors.append(f"{rom_path}:{lineno}: invalid aliases {aliases_s!r}")
                            break
                        if w in r_seen:
                            errors.append(f"{rom_path}:{lineno}: duplicate entry {w!r}")
                            break
                        r_seen.add(w)
                        sk = (-freq, w)
                        if r_prev is not None and sk < r_prev:
                            errors.append(f"{rom_path}:{lineno}: unsorted entry {w!r}")
                            break
                        r_prev = sk

            tri_path = locale_dir / "akshar_ne_trigrams_v1.tsv"
            if tri_path.exists():
                with tri_path.open("r", encoding="utf-8") as f:
                    t_hdr = f.readline().rstrip("\n")
                    if not t_hdr.startswith("# akshar-trigrams-v1 "):
                        errors.append(f"Header mismatch in {tri_path}: {t_hdr!r}")
                    t_prev: Optional[Tuple[int, str, str, str]] = None
                    t_seen: Set[Tuple[str, str, str]] = set()
                    for lineno, line in enumerate(f, start=2):
                        parts = line.rstrip("\n").split("\t")
                        if len(parts) != 4:
                            errors.append(f"{tri_path}:{lineno}: expected 4 columns, got {len(parts)}")
                            break
                        w1, w2, w3, wt_s = parts
                        wt = int(wt_s)
                        if not (1 <= wt <= 255) or not all(
                            tok == unicodedata.normalize("NFC", tok) and is_valid_devanagari_word(tok)
                            for tok in (w1, w2, w3)
                        ):
                            errors.append(f"{tri_path}:{lineno}: invalid trigram or weight")
                            break
                        key3 = (w1, w2, w3)
                        if key3 in t_seen:
                            errors.append(f"{tri_path}:{lineno}: duplicate trigram {key3!r}")
                            break
                        t_seen.add(key3)
                        sk3 = (-wt, w1, w2, w3)
                        if t_prev is not None and sk3 < t_prev:
                            errors.append(f"{tri_path}:{lineno}: unsorted trigram {key3!r}")
                            break
                        t_prev = sk3

            akd_path = locale_dir / "akshar_ne_v1.akd"
            if not akd_path.exists():
                errors.append(f"Missing required binary lexicon: {akd_path}")
            else:
                try:
                    akd_info = akd_compiler.verify_akd(akd_path)
                    expected_akd_words = prov.get("outputs", {}).get("akshar_ne_v1.akd", {}).get("entries")
                    if expected_akd_words is not None and akd_info["word_count"] != expected_akd_words:
                        errors.append(
                            f"{akd_path}: word_count {akd_info['word_count']} != provenance akd entries {expected_akd_words}"
                        )
                except Exception as exc:
                    errors.append(f"AKD verification failed for {akd_path}: {exc}")
            errors.extend(verify_nepali_side_files(locale_dir))

    data_json_path = output_dir / "data.json"
    if not data_json_path.exists():
        errors.append(f"Missing {data_json_path}")
    else:
        data_obj = json.loads(data_json_path.read_text(encoding="utf-8"))
        if not isinstance(data_obj, dict) or len(data_obj) < 35000:
            errors.append(f"{data_json_path} expected >=35000 word entries")

    if errors:
        for err in errors:
            print(f"[VERIFY FAIL] {err}", file=sys.stderr)
        return 1

    print(f"[VERIFY OK] All dictionary assets and PROVENANCE.json SHA-256 checksums verified in {output_dir}")
    return 0


def unreachable_key_report(
    ne_dir: Path,
    entries: Dict[str, Tuple[int, int]],
    pairs: Dict[str, Dict[str, int]],
) -> List[str]:
    """One line per file that holds a key the engine cannot reach (empty when all can be found).

    A key is reachable when it equals what the engine searches for after normalizing that same
    key (``orthography_repairs.is_reachable_key``). Checked: every entry of the lexicon, both words
    of every pair, and both columns of the alias table. An alias input is matched against the text
    as typed, before joiners are removed, so it only has to be in Devanagari normal form.
    """
    report: List[str] = []

    def check(what: str, keys: Iterable[str], rule: Callable[[str], bool]) -> None:
        bad = [k for k in keys if not rule(k)]
        if bad:
            shown = [k.replace("\u200d", "<ZWJ>").replace("\u200c", "<ZWNJ>") for k in bad[:8]]
            report.append(f"{what}: {len(bad)} unreachable, for example {shown}")

    check("akshar_ne_v1.tsv entries", entries, orthography_repairs.is_reachable_key)
    check(NEPALI_PAIRS_FILE + " first words", pairs, orthography_repairs.is_reachable_key)
    seconds = {w for table in pairs.values() for w in table}
    check(NEPALI_PAIRS_FILE + " second words", seconds, orthography_repairs.is_reachable_key)
    aliases_path = ne_dir / NEPALI_ALIASES_FILE
    if aliases_path.is_file():
        try:
            rows = orthography_repairs.read_alias_table(aliases_path)
        except ValueError:
            rows = []
        check(NEPALI_ALIASES_FILE + " preferred forms", {r[1] for r in rows}, orthography_repairs.is_reachable_key)
        check(
            NEPALI_ALIASES_FILE + " inputs", {r[0] for r in rows},
            lambda k: akd_compiler.normalize_devanagari(k) == k,
        )
    return report


def verify_recognition_tail(ne_dir: Path, entries: Dict[str, Tuple[int, int]], reader: "akd_compiler.AkdReader") -> List[str]:
    """The recognition tail of the binary lexicon against the record and the packs' lists.

    The tail must hold exactly the words that ``recognition_tail.tail_for_build`` gives for the
    lists PROVENANCE.json names (each with the recorded sha256), every one of them reachable by a
    lookup (contract C6.7), none of them an entry or an input of the alias table. A file without
    a recorded tail must hold none.
    """
    akd_name = "akshar_ne_v1.akd"
    try:
        held = reader.tail_words()
    except ValueError as exc:
        return [f"{ne_dir / akd_name}: recognition tail unreadable ({exc})"]
    prov_path = ne_dir / "PROVENANCE.json"
    record: Dict[str, object] = {}
    if prov_path.is_file():
        outputs = json.loads(prov_path.read_text(encoding="utf-8")).get("outputs", {})
        record = outputs.get(akd_name, {}).get("recognition_tail", {})
    lists: Dict[str, Dict[str, str]] = dict(record.get("lists", {}))  # type: ignore[arg-type]
    if not lists:
        return [f"{ne_dir / akd_name}: holds {len(held)} recognition words that PROVENANCE.json does not record"] if held else []
    errors: List[str] = []
    repo_root = _PIPELINE_DIR.parent.parent
    folders: Set[Path] = set()
    for pack, item in lists.items():
        path = repo_root / item["file"]
        if not path.is_file():
            errors.append(f"recognition list of pack {pack} is missing: {item['file']}")
        elif sha256_file(path) != item["sha256"]:
            errors.append(f"recognition list of pack {pack} is not the recorded file: {item['file']}")
        folders.add(path.parent.parent)
    if errors or len(folders) != 1:
        return errors or ["the recorded recognition lists are not in one packs folder"]
    try:
        tail = recognition_tail_of(ne_dir, entries, list(lists), folders.pop())
    except SystemExit as exc:
        return [str(exc)]
    wanted = tail.words if tail is not None else []
    if held != wanted:
        only_lists = sorted(set(wanted) - set(held))[:5]
        only_binary = sorted(set(held) - set(wanted))[:5]
        errors.append(
            f"{ne_dir / akd_name}: recognition tail differs from the lists: {len(held)} words held, "
            f"{len(wanted)} wanted, only in the lists {only_lists}, only in the binary {only_binary}"
        )
    if record.get("words") != len(held):
        errors.append(f"{ne_dir / akd_name}: {len(held)} recognition words, PROVENANCE.json says {record.get('words')}")
    count, examples = orthography_repairs.unreachable_keys(held)
    if count:
        errors.append(f"{ne_dir / akd_name}: recognition tail: {count} unreachable, for example {examples}")
    return errors


def verify_nepali_side_files(ne_dir: Path) -> List[str]:
    """Checks that tie the Nepali files to one another.

    The binary lexicon must hold exactly the rows of the text lexicon (weight scaled as the Kotlin
    loader scales it, flags unchanged, contract C1); the continuation file must only name entries;
    the alias table (contract C3) must have the fixed header, a known kind per row, a preferred
    form that is an entry, and no input that is itself offered as an entry.
    """
    errors: List[str] = []
    tsv_path = ne_dir / "akshar_ne_v1.tsv"
    akd_path = ne_dir / "akshar_ne_v1.akd"
    if not tsv_path.exists() or not akd_path.exists():
        return errors
    try:
        entries = read_nepali_tsv(tsv_path)
    except (ValueError, OSError) as exc:
        return [f"{tsv_path}: unreadable ({exc})"]
    try:
        reader = akd_compiler.AkdReader(akd_path.read_bytes())
        in_akd = {word: (freq, flags) for word, freq, flags in reader.iter_words()}
    except Exception as exc:
        return [f"{akd_path}: unreadable ({exc})"]
    if in_akd != entries:
        only_text = sorted(set(entries) - set(in_akd))[:5]
        only_binary = sorted(set(in_akd) - set(entries))[:5]
        differ = sorted(w for w in entries if w in in_akd and entries[w] != in_akd[w])[:5]
        errors.append(
            f"{akd_path} does not hold the rows of {tsv_path.name}: only in text {only_text}, "
            f"only in binary {only_binary}, different weight or flags {differ}"
        )
    errors.extend(
        f"{ne_dir}: {line}" for line in unreachable_key_report(ne_dir, entries, read_nepali_pairs(ne_dir / NEPALI_PAIRS_FILE))
    )
    for word, (_freq, flags) in in_akd.items():
        fault = tiers.check_flags(flags)
        if fault is not None:
            errors.append(f"{akd_path}: {word!r}: {fault}")
            break
    errors.extend(verify_recognition_tail(ne_dir, entries, reader))

    pairs_path = ne_dir / NEPALI_PAIRS_FILE
    if not pairs_path.exists():
        errors.append(f"Missing {pairs_path}")
    else:
        with pairs_path.open("r", encoding="utf-8") as f:
            header = f.readline().rstrip("\n")
            if header != NEPALI_PAIRS_HEADER:
                errors.append(f"Header mismatch in {pairs_path}: {header!r}")
            seen_pairs: Set[Tuple[str, str]] = set()
            for lineno, line in enumerate(f, start=2):
                parts = line.rstrip("\n").split("\t")
                if len(parts) != 3 or not parts[2].isdigit() or not 1 <= int(parts[2]) <= 255:
                    errors.append(f"{pairs_path}:{lineno}: expected word, word, weight 1..255")
                    break
                if parts[0] not in entries or parts[1] not in entries:
                    errors.append(f"{pairs_path}:{lineno}: pair names a word that is not an entry")
                    break
                if (parts[0], parts[1]) in seen_pairs:
                    errors.append(f"{pairs_path}:{lineno}: duplicate pair")
                    break
                seen_pairs.add((parts[0], parts[1]))

    aliases_path = ne_dir / NEPALI_ALIASES_FILE
    if not aliases_path.exists():
        errors.append(f"Missing {aliases_path}")
    else:
        try:
            alias_rows = orthography_repairs.read_alias_table(aliases_path)
        except ValueError as exc:
            return errors + [f"{aliases_path}: {exc}"]
        seen_inputs: Set[str] = set()
        for source, preferred, kind in alias_rows:
            if kind not in orthography_repairs.ALIAS_KINDS:
                errors.append(f"{aliases_path}: unknown kind {kind!r} for {source!r}")
            elif preferred not in entries:
                errors.append(f"{aliases_path}: preferred form {preferred!r} of {source!r} is not an entry")
            elif source in seen_inputs:
                errors.append(f"{aliases_path}: input {source!r} is listed twice")
            elif source in entries and tiers.tier_of(entries[source][1]) != tiers.TIER_MISSPELLING:
                errors.append(f"{aliases_path}: input {source!r} is also offered as an entry")
            else:
                seen_inputs.add(source)
                continue
            break
    return errors


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    script_dir = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(
        description="Build and verify reproducible Akshar Nepali & English dictionary assets."
    )
    parser.add_argument(
        "--sources",
        type=Path,
        default=script_dir / "sources.json",
        help="Path to pinned sources.json manifest.",
    )
    parser.add_argument(
        "--cache-dir",
        type=Path,
        default=Path("/tmp/akshar-dict-cache"),
        help="External cache directory for raw downloaded upstream files (default: /tmp/akshar-dict-cache).",
    )
    parser.add_argument(
        "--extra-nepali",
        type=Path,
        action="append",
        default=[],
        help="Repeatable path to extra Nepali .tsv (word\\tfreq\\tflags) or .txt wordlist to merge.",
    )
    parser.add_argument(
        "--extra-bigrams",
        type=Path,
        action="append",
        default=[],
        help="Repeatable path to optional Nepali bigram .tsv (word1\\tword2\\tfreq) to merge.",
    )
    parser.add_argument(
        "--extra-trigrams",
        type=Path,
        action="append",
        default=[],
        help="Repeatable path to optional Nepali trigram .tsv (word1\\tword2\\tword3\\tweight) to merge.",
    )
    parser.add_argument(
        "--extra-romanized",
        type=Path,
        action="append",
        default=[],
        help=(
            "Repeatable path to optional Nepali Romanized alias .tsv "
            "(nepali_word\\tfreq\\talias1,alias2,... or nepali_word\\talias1|alias2) to merge."
        ),
    )
    parser.add_argument(
        "--blocklist",
        type=Path,
        action="append",
        default=[],
        help="Repeatable path to blocklist file; marks matching entries with bit 1 (FLAG_OFFENSIVE).",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=Path("app/src/main/assets/ime/dict"),
        help="Output dictionary assets directory (default: app/src/main/assets/ime/dict).",
    )
    parser.add_argument(
        "--max-nepali",
        type=int,
        default=DEFAULT_MAX_NEPALI,
        help="Target maximum unique Nepali words before --extra-nepali merges (default: 50000).",
    )
    parser.add_argument(
        "--max-english",
        type=int,
        default=58000,
        help="Target maximum unique English words (default: 58000).",
    )
    parser.add_argument(
        "--no-download",
        action="store_true",
        help="Require cached upstream inputs without network requests.",
    )
    parser.add_argument(
        "--verify-only",
        action="store_true",
        help="Verify generated assets & PROVENANCE.json SHA-256 checksums without downloading or rebuilding.",
    )
    parser.add_argument(
        "--rebuild-akd-only",
        action="store_true",
        help=(
            "Recompile akshar_ne_v1.akd from the akshar_ne_v1.tsv and akshar_ne_bigrams_v1.tsv already in "
            "--output-dir. Needs no network and no upstream file; gives the same bytes as the full build."
        ),
    )
    parser.add_argument(
        "--foss-only",
        action="store_true",
        help=(
            "Accepted and ignored. Every build is the clean build since the lists of unknown licence were "
            "quarantined (owner decision of 2026-12-24); the flag stays so that existing recipes keep working."
        ),
    )
    parser.add_argument(
        "--configuration",
        choices=NEPALI_CONFIGURATIONS,
        default="base",
        help=(
            "Which packs feed the Nepali lexicon. 'base' (default) is the committed lexicon: production "
            "sources only. The other two are measurement builds and must go to an --output-dir outside the app."
        ),
    )
    parser.add_argument("--packs-dir", type=Path, default=PACKS_DIR, help="Folder with one folder per pack.")
    parser.add_argument(
        "--no-recognition-tail", action="store_true",
        help=(
            "Do not compile the packs' recognition word lists (recognition_words.tsv.gz) into akshar_ne_v1.akd "
            "(measurement builds, and the first pass of a rebuild that changes the entries). By default the list "
            "of every pack of the configuration is compiled."
        ),
    )
    parser.add_argument(
        "--recognition-packs", default=None,
        help=(
            "With --rebuild-akd-only: the packs whose recognition lists are compiled, comma-separated (empty for "
            "none). Default: the packs PROVENANCE.json records."
        ),
    )
    parser.add_argument(
        "--internal-dir", type=Path, default=None,
        help="Folder outside the repository with tables of internal-class corpora (experimental configuration).",
    )
    parser.add_argument(
        "--mixture-shares", default="",
        help=(
            "Mixture shares of the groups, for example base=0.4,open-sa=0.6. Default: the shares recorded in "
            "<packs>/mixture.json for the configuration, else equal shares."
        ),
    )
    parser.add_argument(
        "--fit-mixture-on", type=Path, default=None,
        help=(
            "Folder of prepared corpora. The shares are then fitted on dev.txt of every corpus of the "
            "configuration (expectation maximisation, each corpus with the same say) instead of read."
        ),
    )
    parser.add_argument(
        "--extra-admitted", type=Path, action="append", default=[],
        help="Repeatable path to a further admitted-word list (experiments only).",
    )
    parser.add_argument(
        "--with-names-pack", action="store_true",
        help="Add the strong names of the names pack as entries (measurement builds).",
    )
    parser.add_argument(
        "--report-dir", type=Path, default=None,
        help="Folder for the per-entry provenance table and the review lists (never shipped).",
    )
    parser.add_argument(
        "--nepali-only", action="store_true",
        help="Build only ne_NP (measurement builds); the output then fails --verify-only for en_US.",
    )
    return parser.parse_args(argv)


QUARANTINED_LISTS = (
    "extended_headwords.txt.gz",
    "extended_definition_words.txt.gz",
    "extended_compounds.txt.gz",
    "extended_mwe.txt.gz",
)


def _leipzig_tables() -> Dict[str, Path]:
    ext_dir = _PIPELINE_DIR / "sources" / "nepali_extended"
    return {
        "leipzig_freq": ext_dir / "leipzig_nep_news_2020_100k_freq.tsv.gz",
        "leipzig_bigrams": ext_dir / "leipzig_nep_news_2020_100k_bigrams.tsv.gz",
    }


def recognition_tail_of(
    ne_dir: Path, entries: Dict[str, Tuple[int, int]], packs: Sequence[str], packs_dir: Path
) -> Optional[recognition_tail.Tail]:
    """The recognition tail a build with ``packs`` compiles: the words of the packs' recognition
    lists that are not an entry, not an input of the alias table and not marked as read by the
    engine. ``None`` when no named pack has a list. Marks made for another lexicon than the one in
    ``ne_dir`` are refused: a mark says what the engine reads from the records of one lexicon."""
    aliases_path = ne_dir / NEPALI_ALIASES_FILE
    alias_inputs = [row[0] for row in orthography_repairs.read_alias_table(aliases_path)] if aliases_path.is_file() else []
    tail = recognition_tail.tail_of_packs(packs_dir, packs, entries, alias_inputs)
    if tail is None:
        return None
    stale = recognition_tail.stale_marks(packs_dir, packs, ne_dir / "akshar_ne_v1.tsv")
    if stale:
        raise SystemExit(
            "the engine marks of the recognition list of pack(s) " + ", ".join(stale) + " were not made for this "
            "akshar_ne_v1.tsv. Build with --no-recognition-tail, mark the lists again (recognition_tail.py: words, "
            "the engine's check, mark), then run --rebuild-akd-only --recognition-packs " + ",".join(packs)
        )
    return tail


def recognition_packs_of(prov: Dict[str, object]) -> List[str]:
    """The packs whose recognition lists the recorded build compiled into the binary lexicon."""
    akd = prov.get("outputs", {}).get("akshar_ne_v1.akd", {})  # type: ignore[union-attr]
    return list(akd.get("recognition_tail", {}).get("packs", []))


def compile_public_nepali_akd(
    ne_dir: Path,
    provenance_tag: str = "",
    recognition_packs: Sequence[str] = (),
    packs_dir: Path = PACKS_DIR,
) -> Tuple[Dict[str, object], Dict[str, object]]:
    """Compiles ne_NP/akshar_ne_v1.akd from the text files beside it and the recognition lists.

    The entries, their weights (the file value scaled exactly as the Kotlin loader scales it) and
    their flags come from akshar_ne_v1.tsv; the continuation table from akshar_ne_bigrams_v1.tsv.
    The recognition tail is the words of ``<packs>/<pack>/recognition_words.tsv.gz`` of the named
    packs that are not an entry and not an input of akshar_ne_aliases_v1.tsv
    (``recognition_tail.tail_for_build``). The full build and ``--rebuild-akd-only`` both end
    here, so they give the same bytes.
    """
    entries = read_nepali_tsv(ne_dir / "akshar_ne_v1.tsv")
    pairs = read_nepali_pairs(ne_dir / NEPALI_PAIRS_FILE)
    # Build-time reachability check: no key may be written that a lookup cannot find.
    faults = unreachable_key_report(ne_dir, entries, pairs)
    if faults:
        raise SystemExit("unreachable keys, the dictionary is not built:\n  " + "\n  ".join(faults))
    tail = recognition_tail_of(ne_dir, entries, recognition_packs, packs_dir)
    tail_words: List[str] = tail.words if tail is not None else []
    tag = provenance_tag or "akshar_ne_v1;pipeline=2;base=mpp-ne-np-lgpl2.1;weights=production-corpora"
    akd_bytes, akd_stats = akd_compiler.compile_akd_bytes(
        entries=entries, mwe_transitions=pairs, provenance_tag=tag, recognition_tail=tail_words,
    )
    if akd_stats["word_count"] != len(entries):
        raise SystemExit("akshar_ne_v1.tsv holds entries that are not in normal form")
    if akd_stats["recognition_tail_words"] != len(tail_words) or akd_stats["recognition_tail_skipped"]:
        raise SystemExit("the recognition tail holds a word the binary lexicon cannot store")
    # Exactness: the words the compiled tail accepts are the words it was given, and no other.
    if akd_compiler.AkdReader(akd_bytes).tail_words() != tail_words:
        raise SystemExit("the compiled recognition tail does not accept exactly the words it was given")
    ne_akd_path = ne_dir / "akshar_ne_v1.akd"
    ne_akd_path.write_bytes(akd_bytes)
    akd_verify = akd_compiler.verify_akd(ne_akd_path)
    import gzip

    akd_meta: Dict[str, object] = {
        "sha256": sha256_file(ne_akd_path),
        "bytes": ne_akd_path.stat().st_size,
        "gzip_bytes": len(gzip.compress(akd_bytes, compresslevel=9, mtime=0)),
        "entries": akd_stats["word_count"],
        "mwe_and_bigram_heads": akd_stats["mwe_key_count"],
        "format": "AKD1-v1",
        "payload_crc32": akd_verify["payload_crc32"],
        "foss_only": True,
        "compiled_from": ["akshar_ne_v1.tsv", NEPALI_PAIRS_FILE],
    }
    if tail is not None:
        repo_root = _PIPELINE_DIR.parent.parent
        lists: Dict[str, Dict[str, object]] = {}
        for pack in recognition_packs:
            path = packs_dir / pack / recognition_tail.LIST_FILE
            if path.is_file():
                lists[pack] = {"file": lexicon_manifest.repo_path(path, repo_root), "sha256": sha256_file(path)}
        akd_meta["compiled_from"] = ["akshar_ne_v1.tsv", NEPALI_PAIRS_FILE, NEPALI_ALIASES_FILE] + [
            str(record["file"]) for record in lists.values()
        ]
        akd_meta["recognition_tail"] = {
            "meaning": (
                "Words the keyboard knows as words and never offers: not suggested, not completed, not a target "
                "of autocorrection, and not corrected away when typed. Exact: a word is in the tail or it is not."
            ),
            "packs": list(lists),
            "lists": lists,
            "words": len(tail_words),
            "words_per_pack": tail.by_pack,
            "left_out_of_the_lists": tail.left_out,
            "bytes": akd_stats["recognition_tail_bytes"],
            "words_per_source": tail.sources,
        }
    leipzig = _leipzig_tables()
    ext_meta: Dict[str, object] = {
        "foss_only": True,
        "excluded_unknown_license_sources": list(QUARANTINED_LISTS),
        "excluded_note": (
            "Word lists taken from a third-party dump of the Pragya Nepali Brihat Shabdakosh (Nepal Academy). "
            "No licence was found for the data. Quarantined by the owner on 2026-12-24: the files are no longer "
            "in the repository and no build step reads them."
        ),
        "independent_corpus_calibration": {
            "source": "University of Leipzig Corpora Collection (nep_news_2020_100K)",
            "url": "https://downloads.wortschatz-leipzig.de/corpora/nep_news_2020_100K.tar.gz",
            "license": "CC-BY-4.0",
            "contents": "Aggregate word frequencies and adjacent word-pair weights only (zero raw sentences)",
            "files": {
                k: {
                    "path": str(leipzig[k].relative_to(_PIPELINE_DIR.parent.parent)),
                    "sha256": sha256_file(leipzig[k]),
                    "bytes": leipzig[k].stat().st_size,
                }
                for k in ("leipzig_freq", "leipzig_bigrams")
                if leipzig[k].is_file()
            },
        },
    }
    return akd_meta, ext_meta


def parse_mixture_shares(text: str) -> Optional[Dict[str, float]]:
    if not text.strip():
        return None
    shares: Dict[str, float] = {}
    for part in text.split(","):
        name, _, value = part.partition("=")
        shares[name.strip()] = float(value)
    return shares


NEPALI_FLAGS_LEGEND = {
    "1": "OFFENSIVE_OR_NOSUGGEST (suppress unsolicited suggestions; never censors explicit typing)",
    "2": "SECONDARY_VARIANT (accepted spelling beside a leading form)",
    "4": "EXTENDED_VOCABULARY (set for tiers UNVERIFIED, FRAGMENT, MISSPELLING and for RARE entries without corpus evidence)",
    "8": "COMPOUND (hyphenated Devanagari compound)",
    "high_nibble": "tier = (flags >> 4) & 15: " + ", ".join(f"{code} {name}" for code, name in sorted(tiers.TIER_NAMES.items())),
}


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    output_dir: Path = args.output_dir

    if args.verify_only:
        return verify_outputs(output_dir)

    today_utc = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%d")

    if args.rebuild_akd_only:
        ne_dir = output_dir / "ne_NP"
        prov_path = ne_dir / "PROVENANCE.json"
        prov = json.loads(prov_path.read_text(encoding="utf-8"))
        packs = (
            [p for p in args.recognition_packs.split(",") if p] if args.recognition_packs is not None
            else recognition_packs_of(prov)
        )
        manifest = prov.get("lexicon_manifest")
        if isinstance(manifest, dict):
            # The record names the sources of the recognition words per pack; it is written by the full build.
            unrecorded = [p for p in packs if not manifest.get("packs", {}).get(p, {}).get("recognition_words")]
            if unrecorded:
                raise SystemExit(
                    f"[FAIL] the record has no recognition word sources for {unrecorded}: run the full build, "
                    "which reads the packs' manifests"
                )
            fresh = lexicon_manifest.recognition_record(packs, manifest.get("packs", {}))
            if fresh:
                manifest["recognition_words"] = fresh
            else:
                manifest.pop("recognition_words", None)
        akd_meta, ext_meta = compile_public_nepali_akd(ne_dir, recognition_packs=packs, packs_dir=args.packs_dir)
        prov["generated_date_utc"] = today_utc
        prov["extended_akd_sources"] = ext_meta
        prov["outputs"]["akshar_ne_v1.akd"] = akd_meta
        write_json_pretty(prov_path, prov)
        print(
            f"[OK] Rebuilt akshar_ne_v1.akd: {akd_meta['entries']:,} words, "
            f"{akd_meta.get('recognition_tail', {}).get('words', 0):,} recognition words, "  # type: ignore[union-attr]
            f"{akd_meta['mwe_and_bigram_heads']:,} pair heads, "
            f"raw={akd_meta['bytes']/1024:.1f} KB, gzip9={akd_meta['gzip_bytes']/1024:.1f} KB"
        )
        return verify_outputs(output_dir)

    sources = json.loads(args.sources.read_text(encoding="utf-8"))
    cache_dir: Path = args.cache_dir
    cache_dir.mkdir(parents=True, exist_ok=True)

    # Fetch and verify all pinned upstream inputs
    input_paths: Dict[str, Dict[str, Path]] = {}
    input_hashes: Dict[str, Dict[str, str]] = {}
    for locale, loc_meta in sources["locales"].items():
        input_paths[locale] = {}
        input_hashes[locale] = {}
        if args.nepali_only and locale != "ne_NP":
            continue
        for key, fmeta in loc_meta["files"].items():
            dest = cache_dir / fmeta["filename"]
            digest = ensure_downloaded(
                url=fmeta["url"],
                dest=dest,
                expected_sha256=fmeta.get("sha256"),
                no_download=args.no_download,
            )
            input_paths[locale][key] = dest
            input_hashes[locale][key] = digest

    blocklist = load_blocklist(args.blocklist)

    # ---------------- Build Nepali (ne_NP) ----------------
    ne_dir = output_dir / "ne_NP"
    ne_dir.mkdir(parents=True, exist_ok=True)
    inputs = nepali_build_inputs(
        dic_path=input_paths["ne_NP"]["dic"],
        aff_path=input_paths["ne_NP"]["aff"],
        max_words=args.max_nepali,
        extra_paths=args.extra_nepali,
        blocklist=blocklist,
        configuration=args.configuration,
        packs_dir=args.packs_dir,
        internal_dir=args.internal_dir,
        shares=parse_mixture_shares(args.mixture_shares),
        extra_admitted=args.extra_admitted,
        with_names_pack=args.with_names_pack,
        fit_mixture_on=args.fit_mixture_on,
    )
    build = nepali_lexicon.build_lexicon(inputs, log=lambda m: print(f"[ne_NP] {m}", flush=True))
    missing_kotlin = [row[0] for row in build.review["kotlin_intake"] if row[1] == "missing"]
    if missing_kotlin:
        raise SystemExit(f"{len(missing_kotlin)} words of the Kotlin lists are missing from the lexicon: {missing_kotlin[:10]}")
    ne_rows = nepali_tsv_rows(build)
    ne_stats: Dict[str, object] = dict(build.stats)
    ne_stats["total_words"] = len(ne_rows)
    ne_tsv_path = ne_dir / "akshar_ne_v1.tsv"
    write_tsv(ne_tsv_path, NEPALI_TSV_HEADER, ne_rows)

    ne_readme_dst = ne_dir / "README_ne_NP.txt"
    ne_license_dst = ne_dir / "LICENSE_LGPL-2.1.txt"
    shutil.copyfile(input_paths["ne_NP"]["readme"], ne_readme_dst)
    shutil.copyfile(input_paths["ne_NP"]["license"], ne_license_dst)

    extra_pairs = build_nepali_bigrams(args.extra_bigrams) if args.extra_bigrams else []
    pair_rows = nepali_pair_rows(build, extra_pairs)
    pairs_path = ne_dir / NEPALI_PAIRS_FILE
    write_bigram_tsv(pairs_path, NEPALI_PAIRS_HEADER, pair_rows)
    aliases_path = ne_dir / NEPALI_ALIASES_FILE
    alias_count = orthography_repairs.write_alias_table(aliases_path, build.aliases)
    roman_path = ne_dir / NEPALI_ROMAN_FILE
    roman_count = roman_spellings.write_asset(
        [args.packs_dir / g.name / roman_spellings.PACK_FILE for g in inputs.groups if g.name != "internal"],
        set(build.entries) - set(inputs.offensive), roman_path,
    )
    if args.report_dir is not None:
        write_review_lists(build, args.report_dir)

    ne_outputs_meta: Dict[str, Dict[str, object]] = {
        "akshar_ne_v1.tsv": {
            "sha256": sha256_file(ne_tsv_path),
            "bytes": ne_tsv_path.stat().st_size,
            "entries": len(ne_rows),
        },
        NEPALI_PAIRS_FILE: {
            "sha256": sha256_file(pairs_path),
            "bytes": pairs_path.stat().st_size,
            "entries": len(pair_rows),
        },
        NEPALI_ALIASES_FILE: {
            "sha256": sha256_file(aliases_path),
            "bytes": aliases_path.stat().st_size,
            "entries": alias_count,
            "format": "akshar-aliases-v1: input<TAB>preferred<TAB>kind; an input is never offered as output",
        },
        NEPALI_ROMAN_FILE: {
            "sha256": sha256_file(roman_path),
            "bytes": roman_path.stat().st_size,
            "entries": roman_count,
            "format": "akshar-roman-spellings-v1: roman<TAB>word[ word ...]; spellings the sound of the word does not give",
        },
        "README_ne_NP.txt": {
            "sha256": sha256_file(ne_readme_dst),
            "bytes": ne_readme_dst.stat().st_size,
        },
        "LICENSE_LGPL-2.1.txt": {
            "sha256": sha256_file(ne_license_dst),
            "bytes": ne_license_dst.stat().st_size,
        },
    }

    recognition_packs = [] if args.no_recognition_tail else [
        g.name for g in inputs.groups
        if g.name != "internal" and (args.packs_dir / g.name / recognition_tail.LIST_FILE).is_file()
    ]
    akd_meta, ext_meta = compile_public_nepali_akd(ne_dir, recognition_packs=recognition_packs, packs_dir=args.packs_dir)
    ne_outputs_meta["akshar_ne_v1.akd"] = akd_meta

    if args.extra_trigrams:
        trigram_rows = build_nepali_trigrams(args.extra_trigrams)
        trigram_path = ne_dir / "akshar_ne_trigrams_v1.tsv"
        write_trigram_tsv(
            trigram_path,
            NEPALI_TRIGRAMS_HEADER,
            trigram_rows,
        )
        ne_outputs_meta["akshar_ne_trigrams_v1.tsv"] = {
            "sha256": sha256_file(trigram_path),
            "bytes": trigram_path.stat().st_size,
            "entries": len(trigram_rows),
        }

    if args.extra_romanized:
        romanized_rows = build_nepali_romanized(args.extra_romanized)
        romanized_path = ne_dir / "akshar_ne_romanized_v1.tsv"
        write_romanized_tsv(
            romanized_path,
            NEPALI_ROMANIZED_HEADER,
            romanized_rows,
        )
        ne_outputs_meta["akshar_ne_romanized_v1.tsv"] = {
            "sha256": sha256_file(romanized_path),
            "bytes": romanized_path.stat().st_size,
            "entries": len(romanized_rows),
        }

    ne_src = sources["locales"]["ne_NP"]
    corpora_used = ne_stats.pop("corpora_used")
    weight_model = ne_stats.pop("weight_model")
    # The record every other statement about the lexicon is written from (tools/provenance/sync.py).
    repo_root = _PIPELINE_DIR.parent.parent
    manifest = lexicon_manifest.describe(
        configuration=args.configuration,
        packs_in_build=[g.name for g in inputs.groups if g.name != "internal"],
        names_pack_read=inputs.names_path is not None,
        packs_dir=args.packs_dir,
        repo_root=repo_root,
        pipeline_dir=_PIPELINE_DIR,
        entry_tags={e.word: e.sources for e in build.entries.values()},
        pairs=len(pair_rows),
        aliases=alias_count,
        hunspell={
            ne_src["files"][key]["filename"]: input_hashes["ne_NP"][key] for key in ("dic", "aff")
        },
        hunspell_source=ne_src,
        own_files={"offensive_list": OFFENSIVE_LIST, "engine_forms_table": ENGINE_FORMS_TABLE},
        kotlin_words=inputs.kotlin_words,
        extra={
            "extra_nepali": [p.name for p in args.extra_nepali],
            "extra_bigrams": [p.name for p in args.extra_bigrams],
            "extra_admitted": [p.name for p in args.extra_admitted],
            "blocklist": [p.name for p in args.blocklist],
            "with_names_pack": ["yes"] if args.with_names_pack else [],
        },
        internal_statistics=any(g.name == "internal" for g in inputs.groups),
        quarantined=QUARANTINED_LISTS,
        recognition_packs=recognition_packs,
    )
    licence_fields = lexicon_manifest.top_level_licence_fields(manifest, ne_src)
    ne_provenance = {
        "schema_version": "2.0",
        "lexicon_pipeline": nepali_lexicon.PIPELINE_VERSION,
        "locale": "ne-NP",
        "dictionary_version": "akshar_ne_v1",
        "generated_date_utc": today_utc,
        "generator": "tools/dict-pipeline/build_dictionaries.py",
        "configuration": args.configuration,
        "license": licence_fields["license"],
        "license_spdx": licence_fields["license_spdx"],
        "license_boundary": licence_fields["license_boundary"],
        "attribution": licence_fields["attribution"],
        "provisional_frequencies": False,
        "frequency_note": (
            "Every weight is one function of corpus counts: per corpus an additively smoothed relative "
            "frequency, pooled, then Rosengren's adjusted frequency over register parts, on a log scale "
            "from the value of a word without evidence (1) to the most frequent word (1000). The file holds "
            "the weight on the 1..255 scale of the format. No weight is set by hand. Method and every "
            "parameter: docs/linguistics/VOCABULARY_PIPELINE.md."
        ),
        "corpora_used_for_weights_tiers_and_pairs": corpora_used,
        "weight_model": weight_model,
        "engine_forms_table": {
            "file": "tools/dict-pipeline/sources/akshar/" + engine_forms.TABLE_FILE,
            "sha256": sha256_file(ENGINE_FORMS_TABLE) if ENGINE_FORMS_TABLE.is_file() else None,
            "rows": len(inputs.engine_forms or {}),
            "note": "The engine's reading of entries as regular forms (engine_forms.py); lexicon words and rule labels only.",
        },
        "extended_akd_sources": ext_meta,
        "living_essentials_note": (
            "Includes a small audited set of Akshar-contributed living Nepali forms (e.g. तपाईं, र, लाई, "
            "मलाई, गर्नुहोस्, खान्छ, पिउनु), the words of the engine's own Kotlin lists, and corpus words "
            "admitted by sources/packs/base/admitted_words.tsv.gz."
        ),
        "flags_bitmask": NEPALI_FLAGS_LEGEND,
        "sources": {
            key: {
                "filename": fmeta["filename"],
                "url": fmeta["url"],
                "sha256": input_hashes["ne_NP"][key],
            }
            for key, fmeta in ne_src["files"].items()
        },
        "extra_inputs": [str(p) for p in args.extra_nepali],
        "counts": ne_stats,
        "outputs": ne_outputs_meta,
        "lexicon_manifest": manifest,
    }
    if args.extra_bigrams:
        ne_provenance["extra_bigrams_inputs"] = [str(p) for p in args.extra_bigrams]
    if args.extra_trigrams:
        ne_provenance["extra_trigrams_inputs"] = [str(p) for p in args.extra_trigrams]
    if args.extra_romanized:
        ne_provenance["extra_romanized_inputs"] = [str(p) for p in args.extra_romanized]
    write_json_pretty(ne_dir / "PROVENANCE.json", ne_provenance)
    print(
        f"[OK] Built ne_NP ({len(ne_rows):,} entries, {len(pair_rows):,} pairs, {alias_count:,} aliases; "
        f"tiers {ne_stats['entries_per_tier']})"
    )
    print(
        "[next] PROVENANCE.json now holds the record of this lexicon. When these files replace the ones in the "
        "app, run: python3 tools/provenance/sync.py (then --check)"
    )
    if args.nepali_only:
        return 0

    # ---------------- Build English (en_US) ----------------
    en_dir = output_dir / "en_US"
    en_dir.mkdir(parents=True, exist_ok=True)
    en_rows, data_json_map, en_stats = build_english_dictionary(
        dic_path=input_paths["en_US"]["dic"],
        aff_path=input_paths["en_US"]["aff"],
        max_words=args.max_english,
        blocklist=blocklist,
    )
    en_tsv_path = en_dir / "akshar_en_v1.tsv"
    write_tsv(
        en_tsv_path,
        "# akshar-dict-v1 locale=en-US license=SCOWL-Permissive",
        en_rows,
    )

    data_json_path = output_dir / "data.json"
    write_data_json_compact(data_json_path, data_json_map)

    en_readme_dst = en_dir / "README_en_US.txt"
    shutil.copyfile(input_paths["en_US"]["readme"], en_readme_dst)

    en_src = sources["locales"]["en_US"]
    en_provenance = {
        "schema_version": "1.0",
        "locale": "en-US",
        "dictionary_version": "akshar_en_v1",
        "generated_date_utc": today_utc,
        "generator": "tools/dict-pipeline/build_dictionaries.py",
        "license": en_src["license"],
        "license_spdx": en_src["license_spdx"],
        "license_boundary": en_src["license_boundary"],
        "attribution": en_src["attribution"],
        "provisional_frequencies": True,
        "frequency_note": (
            "Quantized 1..255 tiered frequency weighting boosting top everyday English words "
            "strictly within the SCOWL size-60 vocabulary (100% of emitted words originate from "
            "SCOWL en_US.dic + en_US.aff)."
        ),
        "flags_bitmask": {
            "1": "OFFENSIVE_OR_NOSUGGEST (derived from SCOWL '!' NOSUGGEST flag and optional --blocklist)",
        },
        "sources": {
            key: {
                "filename": fmeta["filename"],
                "url": fmeta["url"],
                "sha256": input_hashes["en_US"][key],
            }
            for key, fmeta in en_src["files"].items()
        },
        "counts": en_stats,
        "outputs": {
            "akshar_en_v1.tsv": {
                "sha256": sha256_file(en_tsv_path),
                "bytes": en_tsv_path.stat().st_size,
                "entries": en_stats["total_words"],
            },
            "../data.json": {
                "sha256": sha256_file(data_json_path),
                "bytes": data_json_path.stat().st_size,
                "entries": en_stats["data_json_words"],
            },
            "README_en_US.txt": {
                "sha256": sha256_file(en_readme_dst),
                "bytes": en_readme_dst.stat().st_size,
            },
        },
    }
    write_json_pretty(en_dir / "PROVENANCE.json", en_provenance)

    print(
        f"[OK] Built en_US ({en_stats['total_words']} TSV words, {en_stats['data_json_words']} data.json words: "
        f"{en_stats['unique_valid_roots']} SCOWL roots + {en_stats['affix_expanded_words']} affix expanded)"
    )

    return verify_outputs(output_dir)


if __name__ == "__main__":
    raise SystemExit(main())
