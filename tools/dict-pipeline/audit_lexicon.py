#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Reproducible audit of every Nepali linguistic resource Akshar ships or keeps in the repository.

The audit only reads. It never rewrites a word, a dictionary or a build input. It writes one JSON
summary (``audit.json``) with stable keys and one TSV per finding type to an output directory that
is outside the repository by default.

Every judgement made here is rule based. A rule that cannot decide says so (``undecided``). The
foreign-origin and redundancy findings are indicators for a later cleaning stage, not verdicts.
The missing-basics list is written from the project grammar skill
(``docs/skills/nepali-byakaran``) and never from a benchmark file.

Run from the repository root:

    python3 tools/dict-pipeline/audit_lexicon.py [--output-dir DIR]

Pure Python 3 standard library. The output is deterministic for unchanged inputs.
"""

from __future__ import annotations

import argparse
import ast
import gzip
import hashlib
import json
import os
import random
import re
import sys
import unicodedata
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Callable, Dict, Iterable, List, Optional, Sequence, Set, Tuple

_PIPELINE_DIR = Path(__file__).resolve().parent
if str(_PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_DIR))

import akd_compiler  # noqa: E402

SCHEMA_VERSION = 1
DEFAULT_SEED = 20261224
DEFAULT_SAMPLE_SIZE = 200

# ---------------------------------------------------------------------------------------------
# Characters
# ---------------------------------------------------------------------------------------------

VIRAMA = "\u094d"
NUKTA = "\u093c"
ZWJ = "\u200d"
ZWNJ = "\u200c"
CANDRABINDU = "\u0901"
ANUSVARA = "\u0902"
VISARGA = "\u0903"
JOINERS = {ZWJ, ZWNJ}

CONSONANTS = {chr(c) for c in range(0x0915, 0x093A)} | {chr(c) for c in range(0x0958, 0x0960)}
CONSONANTS |= {chr(c) for c in range(0x0978, 0x0980)}
INDEPENDENT_VOWELS = {chr(c) for c in range(0x0904, 0x0915)} | {"\u0960", "\u0961"}
INDEPENDENT_VOWELS |= {chr(c) for c in range(0x0972, 0x0978)}
MATRAS = {chr(c) for c in range(0x093E, 0x094D)} | {
    "\u093a", "\u093b", "\u094e", "\u094f", "\u0955", "\u0956", "\u0957", "\u0962", "\u0963",
}
SIGNS = {"\u0900", CANDRABINDU, ANUSVARA, VISARGA}
DIGITS = set("0123456789") | {chr(c) for c in range(0x0966, 0x0970)}
DANDA_AND_ABBREVIATION = {"\u0964", "\u0965", "\u0970", "\u0971"}
ASCII_PUNCT = set("!\"#$%&'()*+,./:;<=>?@[\\]^_`{|}~\u2018\u2019\u201c\u201d\u2013\u2014\u2026")

# Sequences that render like one vowel but are stored as two or more code points.
LOOKALIKE_SEQUENCES: Tuple[Tuple[str, str], ...] = (
    ("\u0905\u093e\u0947", "\u0913"),
    ("\u0905\u093e\u0948", "\u0914"),
    ("\u0905\u093e", "\u0906"),
    ("\u0905\u094b", "\u0913"),
    ("\u0905\u094c", "\u0914"),
    ("\u0905\u0947", "\u090f"),
    ("\u0905\u0948", "\u0910"),
    ("\u090f\u0947", "\u0910"),
    ("\u0906\u0947", "\u0913"),
    ("\u0906\u0948", "\u0914"),
    ("\u093e\u0947", "\u094b"),
    ("\u093e\u0948", "\u094c"),
)

# ---------------------------------------------------------------------------------------------
# Normalisation
# ---------------------------------------------------------------------------------------------


def canonical(word: str) -> str:
    """The form the runtime lexicon stores (port of the Kotlin composer), after NFC."""
    return akd_compiler.normalize_devanagari(unicodedata.normalize("NFC", word))


def _is_eyelash_joiner(chars: Sequence[str], i: int) -> bool:
    return chars[i] == ZWJ and i >= 2 and chars[i - 1] == VIRAMA and chars[i - 2] == "\u0930"


def _mark_order(ch: str) -> int:
    if ch == NUKTA:
        return 0
    if ch in MATRAS or ch == VIRAMA:
        return 1
    if ch in (CANDRABINDU, ANUSVARA, "\u0900"):
        return 2
    return 3


def strip_cosmetic_joiners(word: str) -> str:
    """Removes ZWJ/ZWNJ except the eyelash-ra joiner, which changes the word's spelling."""
    if ZWJ not in word and ZWNJ not in word:
        return word
    return "".join(c for i, c in enumerate(word) if c not in JOINERS or _is_eyelash_joiner(word, i))


def repair_lookalikes(word: str) -> str:
    for bad, good in LOOKALIKE_SEQUENCES:
        if bad in word:
            word = word.replace(bad, good)
    return word


def reorder_marks(word: str) -> str:
    """Puts nukta, vowel sign, nasal sign and visarga in one order and drops doubled marks."""
    out: List[str] = []
    run: List[str] = []

    def flush() -> None:
        if run:
            ordered = sorted(run, key=_mark_order)
            previous = ""
            for c in ordered:
                if c != previous:
                    out.append(c)
                previous = c
            run.clear()

    for c in word:
        if c == NUKTA or c in MATRAS or c in SIGNS:
            run.append(c)
        else:
            flush()
            out.append(c)
    flush()
    return "".join(out)


def variant_key(word: str) -> str:
    """Two strings with one key are the same word written with different code points."""
    decomposed = unicodedata.normalize("NFD", word)
    decomposed = strip_cosmetic_joiners(decomposed)
    return repair_lookalikes(reorder_marks(repair_lookalikes(decomposed)))


def variant_types(a: str, b: str) -> List[str]:
    """Names the differences between two raw strings that share one variant key."""
    kinds: List[str] = []
    na, nb = unicodedata.normalize("NFD", a), unicodedata.normalize("NFD", b)
    if na == nb:
        return ["nfc_nfd_or_precomposed_nukta"]
    if strip_cosmetic_joiners(na) != na or strip_cosmetic_joiners(nb) != nb:
        na, nb = strip_cosmetic_joiners(na), strip_cosmetic_joiners(nb)
        kinds.append("zwj_zwnj")
    if na != nb:
        ra, rb = repair_lookalikes(na), repair_lookalikes(nb)
        if (ra, rb) != (na, nb):
            kinds.append("lookalike_vowel_sequence")
            na, nb = ra, rb
    if na != nb:
        kinds.append("mark_order_or_doubled_mark")
    return kinds or ["other"]


def base_letters(word: str) -> int:
    return sum(1 for c in word if c in CONSONANTS or c in INDEPENDENT_VOWELS)


def has_devanagari(text: str) -> bool:
    return any("\u0900" <= c <= "\u097f" for c in text)


# ---------------------------------------------------------------------------------------------
# Validation
# ---------------------------------------------------------------------------------------------


def malformed_reasons(word: str) -> List[str]:
    """Structural faults of one token (a hyphenated compound is checked part by part)."""
    reasons: List[str] = []

    def add(reason: str) -> None:
        if reason not in reasons:
            reasons.append(reason)

    if not word:
        return ["empty"]
    if any(c in DIGITS for c in word):
        add("digit")
    if any(c in DANDA_AND_ABBREVIATION or c in ASCII_PUNCT for c in word):
        add("punctuation")
    for c in word:
        if not ("\u0900" <= c <= "\u097f") and c not in JOINERS and c != "-" and c not in DIGITS:
            if c not in ASCII_PUNCT:
                add("non_devanagari")
    if word.startswith("-") or word.endswith("-") or "--" in word:
        add("bad_hyphen")

    for part in (p for p in word.split("-") if p):
        prev = ""
        for i, c in enumerate(part):
            if i == 0 and (c in MATRAS or c in SIGNS or c in (VIRAMA, NUKTA)):
                add("leading_combining_mark")
            elif c in MATRAS:
                if prev in INDEPENDENT_VOWELS:
                    add("vowel_sign_after_independent_vowel")
                elif prev in MATRAS:
                    add("vowel_sign_after_vowel_sign")
                elif prev == VIRAMA:
                    add("vowel_sign_after_virama")
                elif prev in SIGNS:
                    add("vowel_sign_after_nasal_or_visarga")
                elif prev not in CONSONANTS and prev != NUKTA:
                    add("stray_vowel_sign")
            elif c == VIRAMA:
                if prev == VIRAMA:
                    add("doubled_virama")
                elif prev in MATRAS:
                    add("virama_after_vowel_sign")
                elif prev not in CONSONANTS and prev != NUKTA and prev != "\u0905":
                    add("stray_virama")
            elif c == NUKTA:
                if prev not in CONSONANTS:
                    add("stray_nukta")
            elif c in SIGNS:
                if prev == VIRAMA:
                    add("nasal_or_visarga_after_virama")
                elif prev in SIGNS and c != VISARGA:
                    add("doubled_nasal_or_visarga")
            elif c in JOINERS:
                nxt = part[i + 1] if i + 1 < len(part) else ""
                if i == 0 or i == len(part) - 1:
                    add("joiner_at_word_edge")
                elif prev != VIRAMA and nxt != VIRAMA:
                    add("joiner_without_virama")
            prev = c
        if len(part) == 2 and part[0] in CONSONANTS and part[1] == VIRAMA:
            add("lone_consonant_with_virama")
    if not any(c in CONSONANTS or c in INDEPENDENT_VOWELS or c == "\u0950" for c in word):
        add("no_devanagari_letter")
    return reasons


def shape_indicators(word: str) -> List[str]:
    """Shapes worth a look that are not faults."""
    found: List[str] = []
    if len(word) == 1 and (word in CONSONANTS or word in INDEPENDENT_VOWELS):
        found.append("single_letter")
    if word.endswith(VIRAMA):
        found.append("virama_final")
    if "\u0905" + VIRAMA in word:
        found.append("glottal_a_virama")
    if len(word) > 24:
        found.append("longer_than_24_code_points")
    if re.search(r"(.)\1\1", word):
        found.append("same_character_three_times")
    return found


# Words that Nepali also uses (था, लिए, क्या, रही, होता, शायद, ज्यादा) are left out on purpose.
HINDI_FUNCTION_WORDS = frozenset(
    "है हैं थी नहीं और क्यों क्यूँ मैं तुम यह वह ये वे इस में से कुछ लेकिन भी गयी हुआ हुई हुए किया किये करना करता "
    "करती करते होती होते होगा होगी चाहिए आपका आपकी अपना अपने अपनी कौन कैसे कैसा जैसे ऐसे वैसे सकता सकती सकते "
    "वाले क्योंकि इसलिए अगर सिर्फ तक बाद मुझे तुझे उन्हें इन्हें हमें हमारा तुम्हारा उनकी इसका इसकी इसके उसके".split()
)
# Single ेगा/ेगी endings and याँ are common inside Nepali words (वेगी, नेगी, दायाँ), so they are not used.
HINDI_VERB_ENDINGS = ("ेंगे", "ेंगी", "ओगे", "ओगी", "ूंगा", "ूँगा", "ूंगी", "ऊंगा", "ऊँगा", "एंगे")
HINDI_PLURAL_ENDINGS = ("ों", "ओं")
NON_NEPALI_VOWELS = set("\u0904\u090d\u090e\u0911\u0912\u0945\u0946\u0949\u094a")
NUKTA_LETTERS = set("\u0929\u0931\u0934\u0958\u0959\u095a\u095b\u095c\u095d\u095e\u095f")
RARE_SANSKRIT = set("\u0960\u0961\u0962\u0963\u090c\u093d\u0944")


def foreign_indicators(word: str, infinitives: Optional[Set[str]] = None) -> List[str]:
    found: List[str] = []
    if NUKTA in word or any(c in NUKTA_LETTERS for c in word):
        found.append("nukta_letter")
    if any(c in NON_NEPALI_VOWELS for c in word):
        found.append("candra_or_short_vowel")
    if word.endswith(VISARGA):
        found.append("visarga_final_sanskrit_form")
    # डाम्, थाम् and the like are imperatives of म् stems, not Sanskrit forms.
    if word.endswith("\u092e" + VIRAMA) and word + "नु" not in (infinitives or set()):
        found.append("m_virama_final_sanskrit_form")
    if any(c in RARE_SANSKRIT or "\u0951" <= c <= "\u0954" for c in word):
        found.append("vedic_or_rare_sanskrit_sign")
    if word in HINDI_FUNCTION_WORDS:
        found.append("hindi_function_word")
    if base_letters(word) >= 2 and word.endswith(HINDI_VERB_ENDINGS):
        found.append("hindi_verb_ending")
    if base_letters(word) >= 2 and word.endswith(HINDI_PLURAL_ENDINGS):
        found.append("hindi_plural_ending")
    return found


# ---------------------------------------------------------------------------------------------
# Sources
# ---------------------------------------------------------------------------------------------


@dataclass
class Entry:
    text: str
    freq: Optional[int] = None
    flags: int = 0
    group: str = ""


@dataclass
class Source:
    name: str
    kind: str  # lexicon | phrases | ngrams | aliases | rules | auxiliary
    role: str
    licence: str
    files: List[str]
    entries: List[Entry] = field(default_factory=list)
    in_vocabulary: bool = True
    notes: str = ""

    def tokens(self, text: str) -> List[str]:
        parts = text.split() if self.kind != "lexicon" else [text]
        return [canonical(p) for p in parts if has_devanagari(p)]

    def words(self) -> Set[str]:
        out: Set[str] = set()
        for e in self.entries:
            out.update(self.tokens(e.text))
        return out


def read_lines(path: Path) -> List[str]:
    opener = gzip.open if path.suffix == ".gz" else open
    with opener(path, "rt", encoding="utf-8") as handle:
        return [line.rstrip("\r\n") for line in handle]


def data_rows(path: Path) -> Iterable[List[str]]:
    for line in read_lines(path):
        stripped = line.lstrip("\ufeff")
        if not stripped.strip() or stripped.startswith("#"):
            continue
        yield stripped.split("\t")


def kotlin_string_blocks(text: str) -> Dict[str, str]:
    """Triple-quoted ``const val`` / ``val`` blocks of a Kotlin file, by name."""
    pattern = re.compile(r'val\s+([A-Z_0-9]+)\s*(?::\s*String)?\s*=\s*"""(.*?)"""', re.S)
    return {m.group(1): m.group(2) for m in pattern.finditer(text)}


def kotlin_literals(text: str) -> List[str]:
    """Devanagari words inside ordinary string literals, comments removed."""
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.S)
    words: List[str] = []
    for line in text.split("\n"):
        line = line.split("//")[0]
        for match in re.finditer(r'"((?:[^"\\\n]|\\.)*)"', line):
            literal = match.group(1)
            literal = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), literal)
            words.extend(w for w in re.findall(r"[\u0900-\u097f\u200c\u200d]+", literal) if has_devanagari(w))
    return words


def lexicon_block_entries(block: str, group: str) -> List[Entry]:
    entries = []
    for line in block.split("\n"):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split()
        freq = int(parts[1]) if len(parts) > 1 and parts[1].isdigit() else None
        entries.append(Entry(parts[0].replace("~", ZWJ), freq, group=group))
    return entries


def ngram_block_entries(block: str, order: int) -> List[Entry]:
    entries = []
    for line in block.split("\n"):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split()
        if len(parts) < order:
            continue
        weight = int(parts[order]) if len(parts) > order and parts[order].isdigit() else 50
        entries.append(Entry(" ".join(parts[:order]).replace("~", ZWJ), weight))
    return entries


KOTLIN_DIR = "core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics"
DICT_DIR = "app/src/main/assets/ime/dict/ne_NP"
EXT_DIR = "tools/dict-pipeline/sources/nepali_extended"
VOICE_RULES = "app/src/shrota/assets/voice/shrota/boundary-rules.v1.json"
EMOJI_TSV = "app/src/main/assets/ime/emoji/akshar_emoji_ne.tsv"

RULE_FILES = (
    "NepaliVerbForms", "NepaliWordForms", "NepaliOrthography", "NepaliConservativeCorrector",
    "NepaliAutocorrectEngine", "NikitInspiredEnhancements", "NepaliPadayog", "NepaliGrammarPostProcessor",
    "NepaliMorphologyEngine", "NepaliSentenceBoundary", "NepaliSnippets", "NepaliWordPredictor",
    "RomanizedNepaliTransliterator", "PhoneticSyllableLattice", "NepaliPhonetics", "BikramSambatCalendar",
)

SABDAKOSH_LICENCE = "no licence found for the data (lists quarantined on 2026-12-24)"
QUARANTINED_NOTE = "quarantined on 2026-12-24: not in the source tree, read as empty"
PARTS_LICENCE = "each part keeps its own licence; see lexicon_manifest in PROVENANCE.json"
LEIPZIG_LICENCE = "CC-BY-4.0 (Leipzig Corpora Collection, nep_news_2020_100K)"
MPP_LICENCE = "LGPL-2.1-only for the Hunspell vocabulary; other rows: " + PARTS_LICENCE
APACHE = "Apache-2.0 (written for Akshar)"

# The frequency the lexicon builds up to 2026-12-22 gave to a word of the quarantined lists that no corpus
# attested. The build no longer has such a floor; the audit keeps the figure to stay comparable with its reports.
LEGACY_FLOOR_FREQUENCY = 35

# Frequencies the build script gives to the affix-expansion tiers of the MPP base.
MPP_AFFIX_TIERS = frozenset({116, 117, 118, 119, 120, 121, 122, 123, 124, 125, 128, 164, 176, 184})


def load_sources(root: Path) -> Dict[str, Source]:
    sources: Dict[str, Source] = {}

    def add(source: Source) -> None:
        sources[source.name] = source

    akd = Source(
        "akd_shipped", "lexicon", "shipped runtime lexicon; typing, glide, prediction, autocorrect, voice bonus",
        PARTS_LICENCE,
        [f"{DICT_DIR}/akshar_ne_v1.akd"],
    )
    reader = akd_compiler.AkdReader.from_path(root / akd.files[0])
    akd.entries = [Entry(w, f, fl) for w, f, fl in reader.iter_words()]
    add(akd)

    mpp = Source(
        "mpp_base_tsv", "lexicon", "build input of the AKD; runtime fallback if the AKD fails to load",
        MPP_LICENCE, [f"{DICT_DIR}/akshar_ne_v1.tsv"],
    )
    mpp.entries = [
        Entry(c[0], int(c[1]), int(c[2]) if len(c) > 2 else 0,
              group="affix_expanded" if int(c[1]) in MPP_AFFIX_TIERS else "root_or_curated")
        for c in data_rows(root / mpp.files[0]) if len(c) > 1
    ]
    add(mpp)

    for name, file_name, kind, role in (
        ("ext_headwords", "extended_headwords.txt.gz", "lexicon", "Brihat Sabdakosh headwords, AKD build input"),
        ("ext_definition_words", "extended_definition_words.txt.gz", "lexicon",
         "word forms from Brihat Sabdakosh definition text, AKD build input"),
        ("ext_compounds", "extended_compounds.txt.gz", "lexicon", "hyphenated headwords, AKD build input"),
        ("ext_mwe", "extended_mwe.txt.gz", "phrases", "multi-word headwords, AKD next-word table only"),
    ):
        # These four lists were quarantined on 2026-12-24 and are no longer in the source tree. The audit keeps
        # their columns, so that reports stay comparable, and reads an absent list as empty.
        present = (root / EXT_DIR / file_name).is_file()
        src = Source(
            name, kind, role if present else f"{role} ({QUARANTINED_NOTE})", SABDAKOSH_LICENCE,
            [f"{EXT_DIR}/{file_name}"] if present else [],
        )
        src.entries = [Entry(c[0]) for c in data_rows(root / src.files[0])] if present else []
        add(src)

    freq = Source(
        "leipzig_freq", "lexicon", "corpus counts that calibrate AKD frequencies",
        LEIPZIG_LICENCE, [f"{EXT_DIR}/leipzig_nep_news_2020_100k_freq.tsv.gz"],
    )
    freq.entries = [Entry(c[0], int(c[1])) for c in data_rows(root / freq.files[0]) if len(c) > 1]
    add(freq)

    bigrams = Source(
        "leipzig_bigrams", "ngrams", "corpus word pairs in the AKD next-word table",
        LEIPZIG_LICENCE, [f"{EXT_DIR}/leipzig_nep_news_2020_100k_bigrams.tsv.gz"],
    )
    bigrams.entries = [Entry(f"{c[0]} {c[1]}", int(c[2])) for c in data_rows(root / bigrams.files[0]) if len(c) > 2]
    add(bigrams)

    starter = Source(
        "kotlin_lexicon", "lexicon", "built-in starter lexicon, merged over the AKD at runtime (higher frequency wins)",
        APACHE, [],
    )
    for name in ("LexiconCoreWords", "LexiconEverydayWords", "LexiconFormalWords", "LexiconVerbs",
                 "LexiconGeography"):
        rel = f"{KOTLIN_DIR}/{name}.kt"
        starter.files.append(rel)
        for block_name, block in kotlin_string_blocks((root / rel).read_text(encoding="utf-8")).items():
            starter.entries.extend(lexicon_block_entries(block, f"{name}.{block_name}"))
    add(starter)

    for name, file_name, order in (("kotlin_bigrams", "LexiconBigrams", 2), ("kotlin_trigrams", "LexiconTrigrams", 3)):
        rel = f"{KOTLIN_DIR}/{file_name}.kt"
        src = Source(name, "ngrams", "built-in next-word context", APACHE, [rel])
        for block in kotlin_string_blocks((root / rel).read_text(encoding="utf-8")).values():
            src.entries.extend(ngram_block_entries(block, order))
        add(src)

    aliases = Source(
        "kotlin_aliases", "aliases", "Romanized key to Devanagari candidates in transliteration and glide",
        "MIT (NikitHamal/transliteration direct_ne.tsv, filtered) plus Akshar additions",
        [f"{KOTLIN_DIR}/DirectNepaliAliasesData.kt"],
    )
    for block in kotlin_string_blocks((root / aliases.files[0]).read_text(encoding="utf-8")).values():
        for line in block.split("\n"):
            parts = line.strip().split("\t")
            if len(parts) >= 2:
                aliases.entries.extend(Entry(word, group=parts[0]) for word in parts[1:] if word)
    add(aliases)

    rules = Source(
        "kotlin_rule_literals", "rules", "suffix, closed-class and exception lists inside engine rules",
        APACHE, [], in_vocabulary=False,
        notes="Fragments are expected here: most literals are suffixes or signs, not words.",
    )
    for name in RULE_FILES:
        rel = f"{KOTLIN_DIR}/{name}.kt"
        path = root / rel
        if not path.is_file():
            continue
        rules.files.append(rel)
        rules.entries.extend(Entry(w, group=name) for w in kotlin_literals(path.read_text(encoding="utf-8")))
    add(rules)

    emoji = Source(
        "emoji_keywords", "auxiliary", "Nepali emoji names and search keywords; emoji search only",
        "Unicode-3.0 (CLDR) plus Akshar additions", [EMOJI_TSV], in_vocabulary=False,
    )
    for cols in data_rows(root / EMOJI_TSV):
        if len(cols) >= 3:
            emoji.entries.append(Entry(cols[1]))
            emoji.entries.extend(Entry(k) for k in cols[2].split("|") if k)
    add(emoji)

    voice_path = root / VOICE_RULES
    if voice_path.is_file():
        data = json.loads(voice_path.read_text(encoding="utf-8"))
        voice = Source(
            "voice_boundary_rules", "auxiliary", "word-joining lists applied to voice typing output",
            "MIT; derived by upstream from the Shrota language model (CC BY 4.0)", [VOICE_RULES], in_vocabulary=False,
        )
        for key in sorted(data):
            if isinstance(data[key], list):
                voice.entries.extend(Entry(str(v), group=key) for v in data[key])
        add(voice)

    build = build_script_lists(root / "tools/dict-pipeline/build_dictionaries.py")
    script = Source(
        "build_script_lists", "rules", "frequency tiers, expansion roots and added words in the build script",
        APACHE, ["tools/dict-pipeline/build_dictionaries.py"], in_vocabulary=False,
    )
    for name, words in sorted(build.items()):
        script.entries.extend(Entry(w, group=name) for w in words)
    add(script)

    return sources


def build_script_lists(path: Path) -> Dict[str, List[str]]:
    """Reads the Nepali word constants of the build script without importing or running it."""
    wanted = {
        "NEPALI_TOP_FREQ_TIER1", "NEPALI_TOP_FREQ_TIER2", "NEPALI_CORE_EXPANSION_ROOTS", "NEPALI_LIVING_ESSENTIALS",
    }
    found: Dict[str, List[str]] = {}
    for node in ast.parse(path.read_text(encoding="utf-8")).body:
        if isinstance(node, ast.AnnAssign) and isinstance(node.target, ast.Name) and node.target.id in wanted:
            found[node.target.id] = [
                c.value for c in ast.walk(node.value)
                if isinstance(c, ast.Constant) and isinstance(c.value, str) and has_devanagari(c.value)
            ]
    return found


# ---------------------------------------------------------------------------------------------
# Verb paradigm (for redundancy and missing basics)
# ---------------------------------------------------------------------------------------------

PRESENT_TAILS = ("छ", "छन्", "छु", "छौ", "छौँ", "छौं", "छस्", "छे", "छिन्", "थ्यो", "थे", "थी", "थिन्", "थेँ", "थ्यौँ",
                 "थ्यौ", "दै", "दा", "दो", "दी")
NEGATIVE_TAILS = ("दैन", "दैनन्", "दिन", "दिनन्", "दिनँ", "दैनौँ", "दैनौ", "दैनस्")
PLAIN_TAILS = ("नु", "नू", "न", "ने", "नेछ", "नेछन्", "नेछु", "नेछौँ", "नेछौं", "नेछौ", "नेछस्", "नेछे", "नेछिन्",
               "नेछैन", "नेछैनन्", "नेछैनौँ", "नुस्", "नोस्", "नुहोस्", "ला", "लान्", "लास्")
HONORIFIC_AUX = ("हुन्छ", "हुन्न", "हुन्थ्यो", "हुनेछ", "भयो", "भएन", "भएको", "होस्", "होला")
OBLIGATION_AUX = ("पर्छ", "पर्ने", "पर्दैन", "पर्\u200dयो", "पर्यो", "पर्नेछ", "पर्थ्यो")
# (vowel sign after a consonant stem, the same ending after a vowel stem)
VOWEL_TAILS: Tuple[Tuple[str, str], ...] = tuple(
    (matra + rest, vowel + rest)
    for matra, vowel, rests in (
        ("\u0947", "ए", ("", "को", "का", "की", "र", "न", "नन्", "छ", "छन्", "छु", "\u0901", "स्")),
        ("\u093f", "इ", ("", "न्", "स्", "नन्", "नँ")),
        ("\u0940", "ई", ("",)),
        ("\u094c", "औ", ("", "\u0901", "\u0902", "\u0901ला")),
        ("\u094b", "ओ", ("स्",)),
        ("\u0942", "ऊ", ("", "\u0901", "न्")),
    )
    for rest in rests
)
Y_TAILS = ("यो", "यौ", "यौँ", "यौं")
PASSIVE_TAILS = ("न्छ", "न्छन्", "यो", "एको", "एका", "एकी", "ने", "एन", "एर", "नेछ", "न्थ्यो")
NON_FINITE_TAILS = ("ने", "एको", "एका", "एकी", "ेको", "ेका", "ेकी", "नु")

IRREGULAR_FORMS: Dict[str, Tuple[str, ...]] = {
    "जानु": ("गयो", "गए", "गई", "गएँ", "गयौँ", "गयौ", "गइन्", "गएको", "गएका", "गएकी", "गएर", "गएन", "गएछ"),
    "हुनु": ("भयो", "भए", "भई", "भएँ", "भयौँ", "भयौ", "भइन्", "भएको", "भएका", "भएकी", "भएर", "भएन", "भएछ",
             "छ", "छन्", "छु", "छौ", "छौँ", "हो", "होइन", "हुन्", "थियो", "थिए", "थिएँ", "थिइन्", "छैन", "थिएन"),
}


def verb_forms(infinitive: str) -> Set[str]:
    """Regular forms of an infinitive such as गर्नु or खानु, by the skill's paradigm."""
    if not infinitive.endswith("नु") or len(infinitive) < 3:
        return set()
    stem = infinitive[:-2]
    forms: Set[str] = set(IRREGULAR_FORMS.get(infinitive, ()))
    forms.update(stem + t for t in PLAIN_TAILS)
    forms.update(infinitive + t for t in HONORIFIC_AUX + OBLIGATION_AUX)
    if stem.endswith(VIRAMA):
        body = stem[:-1]
        forms.add(stem)
        forms.add(body)
        forms.update(stem + t for t in PRESENT_TAILS + NEGATIVE_TAILS)
        forms.update(body + matra for matra, _ in VOWEL_TAILS)
        for tail in Y_TAILS:
            forms.add(stem + tail)
            if body.endswith("\u0930"):
                forms.add(stem + ZWJ + tail)
        forms.update(body + "\u093f" + t for t in PASSIVE_TAILS)
    else:
        # A one-letter vowel stem takes न् before छ and थ (खान्छ); आउ and इउ take चन्द्रबिन्दु (आउँछ).
        link = "\u0901" if stem.endswith("उ") else "न्"
        forms.update(stem + link + t for t in PRESENT_TAILS if t not in ("दै", "दा", "दो", "दी"))
        forms.update(stem + "\u0901" + t for t in ("दै", "दा", "दो", "दी") + NEGATIVE_TAILS)
        forms.update(stem + vowel for _, vowel in VOWEL_TAILS)
        forms.update(stem + t for t in Y_TAILS)
        forms.update(stem + "इ" + t for t in PASSIVE_TAILS)
    return forms


def participle_forms(infinitive: str) -> Set[str]:
    stem = infinitive[:-2]
    body = stem[:-1] if stem.endswith(VIRAMA) else stem
    forms = {stem + "ने", infinitive}
    if stem.endswith(VIRAMA):
        forms.update(body + t for t in ("ेको", "ेका", "ेकी"))
    else:
        forms.update(stem + t for t in ("एको", "एका", "एकी"))
    forms.update(f for f in IRREGULAR_FORMS.get(infinitive, ()) if f.endswith(("एको", "एका", "एकी")))
    return forms


# ---------------------------------------------------------------------------------------------
# Redundancy
# ---------------------------------------------------------------------------------------------

CASE_MARKERS = ("ले", "लाई", "को", "का", "की", "मा", "बाट", "हरू", "हरु")
POSTPOSITIONS = (
    "ले", "लाई", "को", "का", "की", "कै", "मा", "मै", "बाट", "बाटै", "देखि", "सँग", "सँगै", "सित", "सम्म", "सम्मै",
    "तिर", "तिरै", "तर्फ", "पट्टि", "भित्र", "भित्रै", "बाहिर", "माथि", "मुनि", "तल", "अघि", "अगाडि", "पछि", "पछाडि",
    "नजिक", "वरिपरि", "भरि", "भर", "बिना", "विना", "सहित", "समेत", "बाहेक", "जस्तो", "जस्तै", "जस्ता", "जस्ती",
    "झैँ", "भन्दा", "प्रति", "द्वारा", "लागि", "निम्ति", "अनुसार", "अन्तर्गत", "बमोजिम", "सम्बन्धी", "विरुद्ध",
    "बारे", "बीच", "बिच", "मध्ये", "मार्फत", "लगायत", "सरह", "उपर",
)
NOMINAL_SUFFIXES = tuple(sorted(POSTPOSITIONS + ("हरू", "हरु"), key=lambda s: (-len(s), s)))


def nominal_analysis(word: str, roots: Set[str], depth: int = 0) -> Optional[Tuple[str, List[str]]]:
    """root + up to three case/plural/postposition suffixes, where the root is itself a listed word."""
    if depth >= 3:
        return None
    for suffix in NOMINAL_SUFFIXES:
        if len(word) <= len(suffix) or not word.endswith(suffix):
            continue
        rest = word[: -len(suffix)]
        if rest in roots and base_letters(rest) >= 2:
            return rest, [suffix]
        deeper = nominal_analysis(rest, roots, depth + 1)
        if deeper:
            return deeper[0], deeper[1] + [suffix]
    return None


def redundant_entries(
    words: Set[str], infinitives: Set[str], headwords: Set[str],
) -> List[Tuple[str, str, str, str, str]]:
    """(word, root, suffix chain, kind, confidence) for entries that a rule could recognise."""
    verb_of: Dict[str, str] = {}
    participles: Dict[str, str] = {}
    for infinitive in sorted(infinitives):
        for form in verb_forms(infinitive):
            verb_of.setdefault(form, infinitive)
        for form in participle_forms(infinitive):
            participles.setdefault(form, infinitive)
    roots = words | set(participles)
    out: List[Tuple[str, str, str, str, str]] = []
    for word in sorted(words):
        nominal = nominal_analysis(word, roots)
        if nominal:
            root, chain = nominal
            # Decompose further while the root is itself only an inflected form (निर्णयहरू).
            while root not in headwords and len(chain) < 3:
                deeper = nominal_analysis(root, roots)
                if not deeper or len(chain) + len(deeper[1]) > 3:
                    break
                root, chain = deeper[0], deeper[1] + chain
            if word not in headwords and base_letters(root) >= 2:
                confidence = "high" if root in headwords or root in participles else "medium"
            elif all(s in CASE_MARKERS for s in chain) and base_letters(root) >= 3:
                confidence = "medium"
            else:
                confidence = "low"
            out.append((word, root, "+".join(chain), "nominal", confidence))
            continue
        infinitive = verb_of.get(word)
        if infinitive is None and word.startswith("न"):
            infinitive = verb_of.get(word[1:])
        if infinitive is not None and infinitive != word:
            confidence = "low" if word in headwords else "medium"
            out.append((word, infinitive, word, "verb", confidence))
    return out


# ---------------------------------------------------------------------------------------------
# Spelling conflicts
# ---------------------------------------------------------------------------------------------

NASAL_BEFORE = {
    "\u0919": "कखगघ", "\u091e": "चछजझ", "\u0923": "टठडढ", "\u0928": "तथदध", "\u092e": "पफबभ",
}


def _fold(table: Dict[str, str]) -> Callable[[str], str]:
    def apply(word: str) -> str:
        for old, new in table.items():
            word = word.replace(old, new)
        return word
    return apply


def fold_nasal_form(word: str) -> str:
    """ङ् ञ् ण् न् म् before their own class, and anusvara/chandrabindu, fold to one sign."""
    out: List[str] = []
    i = 0
    while i < len(word):
        c = word[i]
        if c in NASAL_BEFORE and i + 2 < len(word) and word[i + 1] == VIRAMA and word[i + 2] in NASAL_BEFORE[c]:
            out.append(ANUSVARA)
            i += 2
            continue
        out.append(ANUSVARA if c == CANDRABINDU else c)
        i += 1
    return "".join(out)


def fold_halanta_medial(word: str) -> str:
    final = word.endswith(VIRAMA)
    body = word[:-1] if final else word
    body = body.replace(VIRAMA + ZWJ, "").replace(VIRAMA, "")
    return body + (VIRAMA if final else "")


SPELLING_CLASSES: Tuple[Tuple[str, Callable[[str], str]], ...] = (
    ("hrasva_dirgha_i", _fold({"\u0940": "\u093f", "ई": "इ"})),
    ("hrasva_dirgha_u", _fold({"\u0942": "\u0941", "ऊ": "उ"})),
    ("ba_va", _fold({"व": "ब"})),
    ("sibilant", _fold({"श": "स", "ष": "स"})),
    ("na_nna", _fold({"ण": "न"})),
    ("anusvara_candrabindu", _fold({CANDRABINDU: ANUSVARA})),
    ("nasal_conjunct_or_sign", fold_nasal_form),
    ("nasal_sign_presence", _fold({CANDRABINDU: "", ANUSVARA: ""})),
    ("halanta_final", lambda w: w.rstrip(VIRAMA)),
    ("halanta_medial", fold_halanta_medial),
    ("gya_jnya", _fold({"ज" + VIRAMA + "ञ": "ग" + VIRAMA + "य"})),
    ("ksha_chhya", _fold({"क" + VIRAMA + "ष": "छ" + VIRAMA + "य"})),
    ("ri_vowel", _fold({"\u0943": VIRAMA + "र\u093f", "ऋ": "रि"})),
    ("reph_eyelash", _fold({"र" + VIRAMA + ZWJ: "र" + VIRAMA})),
    ("nukta", lambda w: unicodedata.normalize("NFD", w).replace(NUKTA, "")),
)

# varnavinyas.md section 6: both members are correct.
BOTH_VALID_PAIRS = """
ठूलो ठुलो|मीठो मिठो|धूलो धुलो|रूख रुख|दूध दुध|बूढो बुढो|ठीक ठिक|बीच बिच|झूटो झुटो|बीस बिस|चालीस चालिस|
पच्चीस पच्चिस|उन्नाईस उन्नाइस|स्कुल स्कूल|कानुन कानून|गरिब गरीब|जागिर जागीर|बन्दुक बन्दूक|तरिका तरीका|सहर शहर|
अण्डा अन्डा|झण्डा झन्डा|गुण्डा गुन्डा|एजेण्ट एजेन्ट|पोष्ट पोस्ट|रजिष्ट्रार रजिस्ट्रार|लिम्बू लिम्बु|थारू थारु|
भाञ्जा भान्जा|इञ्जिनियर इन्जिनियर|अंक अङ्क|संघ सङ्घ|सधैँ सधैं|कहीँ कहीं|शेयर सेयर|बिहीबार बिहिबार
"""
# varnavinyas.md sections 1 and 9, SKILL.md section 5: two different words, not one misspelt.
DISTINCT_PAIRS = """
जित जीत|कुद कूद|हुल हूल|दियो दीयो|खालि खाली|तिर तीर|फेरि फेरी|आधी आँधी|अणु अनु|बस वश|यश यस|सब शव|सुन सुन्|
होस होस्|वास बास|लागि लागी|देखि देखी|अनि अनी|यति यती|जति जती|तिन तीन|मलाइ मलाई|बाँस बास|गरि गरी|दिन दीन|कहा कहाँ|त्यही त्यहीँ|यही यहीँ|उ ऊ|उनी ऊनी|दाइ दाइँ|साँस सास|हाँस हास|गाँडी गाडी|
बारि बारी|बारी वारी|मित मीत|रिस रीस|फल फाल|भोलि भोली|सर्ग स्वर्ग|प्रदान प्रधान|अन्न अन्य|देश द्वेष
"""
# Forms the skill writes out as correct.
SKILL_FORMS = frozenset("""
भाइ नाति दाजु बाबु गोरु सम्धी साथी स्वामी हात्ती खसी बहिनी सासू फुपू भाउजू भैँसी व्यापारी सिकर्मी चौधरी मैथिली गाडी
कैँची थाली गाउँ ठाउँ घिउ घाउ धनु पढाइ कमाइ बठ्याइँ बहादुरी इमानदारी गरिबी तिमी उनी हामी आफू अरू यी ती सिकारु दयालु
घरेलु लोभी खेलाडी यति कति जति लागि देखि अनि पनि यसरी कसरी सुस्तरी सरासरी कोही केही यही त्यही चाहिँ क्षत्रिय
राष्ट्रिय इन्द्रिय श्रोत्रिय मानवीय पठनीय नवीन गति दृष्टि विधि ध्वनि कवि कृषि गुरु साधु शत्रु योगी पत्नी श्रीमती
गुणवती तपस्वी अभीष्ट प्रतीक्षा सूक्ति नीरस नीरोग नीरव समीकरण एकीकृत स्वीकार भस्मीभूत शक्ति बुद्धि नीति कीर्ति
शरीर संस्कृति भूमि फूल तीन हात दाइ दिदी छोरी पानी बानी कौसी ऊ पछि माथि मुनि अघि बरु राम्ररी बेसरी बराबरी पूत मीत सात
महान् श्रीमान् जगत् अर्थात् अकस्मात् परिषद् झन् धत् सामाजिक ऐतिहासिक नैतिक औद्योगिक भौगोलिक आँखा कहाँ पाउँदा
अङ्क शङ्ख गङ्गा सङ्घ चञ्चल पञ्च सञ्चार घण्टा दण्ड सन्त सन्दर्भ अन्त्य सम्पत्ति सम्बन्ध सम्भव संयम संरक्षण संलग्न
संवाद संशय संस्कार सिंह अंश संसार हाँस बाँस आँगन काँडा निश्चय पश्चिम कष्ट पृष्ठ कृष्ण ऋषि निष्कर्ष दुष्प्रभाव निष्फल
सुशासन सम्मान सजीव सहकर्मी स्वरूप निस्तेज अवस्था आस्था साउन सास सबै सिसा अम्बर कुटुम्ब चुम्बक विचार अवसर नेतृत्व
गन्तव्य धनवान् बिजोग बेकाम बदनाम बाटो बगैँचा बोको वारिपारि हलुवा देवर ओखर ओठ ओढ्ने ओरालो विषय विश्वास विकास व्यवस्था
बारी वर्ष वचन शान्ति विशेष प्रयास राजस्व ऋण कृपा गृह रिस रिक्सा हरियो क्षेत्र लक्ष्य विज्ञान ज्ञान ग्यास ग्यारेज
महत्त्व तत्त्व उत्तर उद्धार उत्तीर्ण सुक्खा नत्थी बिहीबार शर्मा शाह शेर्पा
""".split())


def _pair_set(text: str) -> Set[frozenset]:
    return {frozenset(item.split()) for item in text.replace("\n", "").split("|") if item.strip()}


BOTH_VALID = _pair_set(BOTH_VALID_PAIRS)
DISTINCT = _pair_set(DISTINCT_PAIRS)


@dataclass
class Decision:
    preferred: str
    status: str  # rule | conditional | both_valid | distinct_words | undecided
    rule: str


def _differing(a: str, b: str) -> Optional[Tuple[int, str, str]]:
    """First differing position and the two characters, for equal-length strings."""
    if len(a) != len(b):
        return None
    for i, (x, y) in enumerate(zip(a, b)):
        if x != y:
            return i, x, y
    return None


def _cluster_after(word: str, i: int) -> str:
    """The consonant a half letter at i is joined to, or ''."""
    return word[i + 2] if i + 2 < len(word) and word[i + 1] == VIRAMA else ""


def decide(kind: str, a: str, b: str, infinitives: Set[str]) -> Decision:
    """Which spelling the grammar skill prefers, when one of its rules settles it."""
    key = frozenset((a, b))
    if key in DISTINCT:
        return Decision("", "distinct_words", "skill_confusable_words")
    if key in BOTH_VALID:
        return Decision("", "both_valid", "skill_both_forms")
    if (a in SKILL_FORMS) != (b in SKILL_FORMS):
        return Decision(a if a in SKILL_FORMS else b, "conditional", "skill_written_example")
    if a in SKILL_FORMS and b in SKILL_FORMS:
        return Decision("", "both_valid", "skill_both_written")

    def only(test: Callable[[str], bool]) -> Optional[str]:
        ta, tb = test(a), test(b)
        return a if ta and not tb else b if tb and not ta else None

    undecided = Decision("", "undecided", "")
    diff = _differing(a, b)

    if kind in ("hrasva_dirgha_i", "hrasva_dirgha_u"):
        noun = only(lambda w: w.endswith("\u093e\u0907")
                    and (w[:-2] + VIRAMA + "नु" in infinitives or w[:-2] + "नु" in infinitives))
        if noun and not (a.endswith("लाई") or b.endswith("लाई")):
            # The causative converb keeps the long vowel (अन्तिम ई दीर्घ), so this holds for the noun.
            return Decision(noun, "conditional", "aai_verbal_noun_is_short")
        if kind == "hrasva_dirgha_i":
            iya = only(lambda w: re.search(r"[\u0915-\u0939]\u0940य(?:ता|को|का|की|मा|ले)?$", w) is not None
                       and base_letters(w) >= 3)
            other = b if iya == a else a
            if iya and not re.search(r"(?:क्रिय|प्रिय|श्रिय|त्रिय|ष्ट्रिय|न्द्रिय)", other):
                return Decision(iya, "conditional", "iiya_suffix_is_long_if_iiya_derivation")
            ti = only(lambda w: w.endswith(("क्ति", "ष्टि", "द्धि", "प्ति")))
            if ti:
                return Decision(ti, "rule", "tatsama_final_ti_dhi_is_short")
            for prefix, exceptions in (
                ("प्रति", ("प्रतीक", "प्रतीक्ष", "प्रतीत", "प्रतीच")), ("परि", ("परीक्ष", "परी")),
                ("अभि", ("अभीष्ट", "अभीर", "अभीप्स")), ("अधि", ("अधीन", "अधीर", "अधीक्ष")),
                ("अति", ("अतीत",)),
            ):
                short = only(lambda w, p=prefix: w.startswith(p) and base_letters(w) >= 3)
                if short:
                    long_form = b if short == a else a
                    if long_form.startswith(exceptions):
                        return undecided
                    return Decision(short, "conditional", "prefix_is_short_if_tatsama_prefix")

        def stem_vowel(w: str) -> bool:
            for tail in ("नु", "नुहोस्", "न्छ", "्छ", "ने", "ेको", "ेर"):
                if w.endswith(tail) and len(w) > len(tail):
                    stem = w[: -len(tail)]
                    if tail in ("्छ", "ेको", "ेर"):
                        stem += VIRAMA
                    return stem + "नु" in infinitives
            return False

        if diff and diff[0] < len(a) - 1:
            short_mark = "\u093f" if kind == "hrasva_dirgha_i" else "\u0941"
            verb = only(lambda w: stem_vowel(w) and w[diff[0]] == short_mark)
            if verb:
                return Decision(verb, "rule", "verb_stem_vowel_is_short")
        return undecided

    if kind == "sibilant" and diff:
        i = diff[0]
        pick = only(lambda w: w[i] == "श" and _cluster_after(w, i) in ("च", "छ"))
        if pick:
            return Decision(pick, "rule", "sha_before_cha")
        pick = only(lambda w: w[i] == "स" and _cluster_after(w, i) in ("त", "थ"))
        if pick:
            return Decision(pick, "rule", "sa_before_ta")
        pick = only(lambda w: w[i] == "ष" and (_cluster_after(w, i) in ("ट", "ठ", "ण")
                                              or (i > 0 and w[i - 1] == "ऋ")))
        if pick:
            return Decision(pick, "conditional", "ssa_before_retroflex_if_tatsama")
        pick = only(lambda w: w[i] == "ष" and _cluster_after(w, i) in ("क", "प", "फ")
                    and i > 0 and w[i - 1] in "\u093f\u0941इउ")
        if pick:
            return Decision(pick, "conditional", "ssa_after_i_u_if_tatsama")
        return undecided

    if kind == "ba_va" and diff:
        i = diff[0]
        pick = only(lambda w: w[i] == "ब" and i >= 2 and w[i - 2:i] == "म" + VIRAMA)
        if pick:
            return Decision(pick, "rule", "ba_after_m")
        pick = only(lambda w: w[i:] in ("वान्", "वती", "वत्") and base_letters(w[:i]) >= 2)
        if pick:
            return Decision(pick, "rule", "va_in_vaan_vati_vat")
        pick = only(lambda w: w[i] == "व" and w[:i].endswith(("त" + VIRAMA, "तव" + VIRAMA)) and i >= 2)
        if pick:
            return Decision(pick, "conditional", "va_in_tva_tavya_if_tatsama")
        return undecided

    if kind == "anusvara_candrabindu" and diff:
        i = diff[0]
        after = a[i + 1:]
        if i > 0 and a[i - 1] in "\u0947\u0948\u094b\u094c\u093f\u0940इईएऐओऔ":
            return Decision("", "both_valid", "either_sign_over_upper_vowel_sign")
        if after and after[0] in "यरलवशषसह":
            pick = only(lambda w: w[i] == ANUSVARA)
            if pick:
                return Decision(pick, "conditional", "anusvara_before_semivowel_sibilant_if_tatsama")
        if after.startswith(("दै", "दा")):
            pick = only(lambda w: w[i] == CANDRABINDU)
            if pick:
                return Decision(pick, "rule", "chandrabindu_in_vowel_stem_participle")
        pick = only(lambda w: w[i] == CANDRABINDU)
        if pick:
            return Decision(pick, "conditional", "chandrabindu_for_nasal_vowel_if_tadbhava_or_loan")
        return undecided

    if kind == "nasal_conjunct_or_sign":
        conjunct = only(lambda w: any(n + VIRAMA + c in w for n, cs in NASAL_BEFORE.items() for c in cs))
        sign = only(lambda w: ANUSVARA in w)
        if conjunct and sign and conjunct != sign:
            for n, cs in NASAL_BEFORE.items():
                for c in cs:
                    if n + VIRAMA + c in conjunct:
                        if n == "\u0919":
                            return Decision("", "both_valid", "velar_cluster_both_written")
                        if sign.startswith("स" + ANUSVARA):
                            return Decision(conjunct, "rule", "sam_sandhi_takes_class_nasal")
                        return Decision(conjunct, "conditional", "class_nasal_if_tatsama")
        return undecided

    if kind == "halanta_final":
        halant = only(lambda w: w.endswith(VIRAMA))
        if halant:
            # मान् follows इ, उ or म् (बुद्धिमान्); विद्यमान and the like are not this suffix.
            if base_letters(halant) >= 3 and (halant.endswith("वान्") or (
                    halant.endswith("मान्") and halant[-5:-4] in ("\u093f", "\u0941", "\u094d", "इ", "उ"))):
                return Decision(halant, "conditional", "vaan_maan_keeps_halanta_if_tatsama")
            stem = halant[:-3] if halant.endswith(("छन्", "छस्")) else None
            if stem is not None and (stem + "नु" in infinitives or stem.rstrip("न\u094d") + "नु" in infinitives):
                return Decision(halant, "rule", "verb_person_ending_keeps_halanta")
            if halant.endswith("ुहोस्"):
                return Decision(halant, "rule", "honorific_hos_keeps_halanta")
        return undecided

    if kind == "reph_eyelash":
        eyelash = only(lambda w: "र" + VIRAMA + ZWJ + "य" in w)
        if eyelash:
            head = eyelash.split("र" + VIRAMA + ZWJ)[0] + "र" + VIRAMA + "नु"
            if head in infinitives:
                return Decision(eyelash, "rule", "eyelash_ra_in_r_stem_verb")
        return undecided

    return undecided


def spelling_pairs(words: Set[str], infinitives: Set[str]) -> List[Tuple[str, str, str, Decision]]:
    """(class, a, b, decision) for every pair of listed words that differ by one confusion class."""
    ordered = sorted(words)
    pairs: List[Tuple[str, str, str, Decision]] = []
    sign_classes = {"anusvara_candrabindu": fold_nasal_form}
    for kind, fold in SPELLING_CLASSES:
        groups: Dict[str, List[str]] = defaultdict(list)
        for word in ordered:
            groups[fold(word)].append(word)
        for members in groups.values():
            if len(members) < 2:
                continue
            for i, a in enumerate(members):
                for b in members[i + 1:]:
                    # Keep each pair in its most specific class only.
                    if kind == "nasal_conjunct_or_sign" and sign_classes["anusvara_candrabindu"](a) == fold(b):
                        if a.replace(CANDRABINDU, ANUSVARA) == b.replace(CANDRABINDU, ANUSVARA):
                            continue
                    if kind == "nasal_sign_presence":
                        if a.count(CANDRABINDU) + a.count(ANUSVARA) == b.count(CANDRABINDU) + b.count(ANUSVARA):
                            continue
                    if kind == "halanta_medial" and a.replace(ZWJ, "") == b.replace(ZWJ, ""):
                        continue
                    pairs.append((kind, a, b, decide(kind, a, b, infinitives)))
    return pairs


# ---------------------------------------------------------------------------------------------
# Word boundaries
# ---------------------------------------------------------------------------------------------

PARTICLES = ("चाहिँ", "चाहिं", "मात्रै", "मात्र", "पनि", "नै")
AUXILIARIES = ("थियो", "थिए", "थिइन्", "छैन", "छन्", "छु", "छौ", "छौँ", "छ")
SECOND_POSTPOSITIONS = ("लागि", "निम्ति", "अगाडि", "पछाडि", "बाहेक")
GENITIVES = ("को", "का")
BOUND_CASE = ("ले", "लाई", "को", "बाट", "मा", "सँग")


def glued_word(word: str, words: Set[str]) -> Optional[Tuple[str, str]]:
    """(fault, suggested split) for a single entry the skill writes as two words."""
    for particle in PARTICLES:
        head = word[: -len(particle)] if word.endswith(particle) else ""
        if not head or head not in words or base_letters(head) < 2:
            continue
        # तन्मात्र is one tatsama word; गर्नै and बिहानै are the emphatic ै on गर्न and बिहान.
        if particle.startswith("मात्र") and head.endswith(VIRAMA):
            continue
        if particle == "नै" and (head.endswith(VIRAMA) or head + "न" in words):
            continue
        return "particle_written_joined", f"{head} {particle}"
    for aux in AUXILIARIES:
        head = word[: -len(aux)] if word.endswith(aux) else ""
        if head.endswith(("दै", "एको", "एका", "एकी", "ेको", "ेका", "ेकी")) and base_letters(head) >= 2:
            return "aspect_auxiliary_written_joined", f"{head} {aux}"
    for second in SECOND_POSTPOSITIONS:
        head = word[: -len(second)] if word.endswith(second) else ""
        if head.endswith(GENITIVES) and base_letters(head) >= 2:
            return "second_postposition_written_joined", f"{head} {second}"
    return None


def split_phrase(tokens: Sequence[str]) -> List[Tuple[str, str]]:
    """(fault, pair) for adjacent tokens the skill writes as one word."""
    found: List[Tuple[str, str]] = []
    for first, second in zip(tokens, tokens[1:]):
        if second in BOUND_CASE and first not in ("को", "के"):
            found.append(("case_marker_written_apart", f"{first} {second}"))
        elif first.endswith("नु") and base_letters(first) >= 2 and re.match(r"^पर(?:्छ|्ने|्\u200dयो|्यो|्दै)", second):
            found.append(("obligation_verb_written_apart", f"{first} {second}"))
    return found


# ---------------------------------------------------------------------------------------------
# Missing basics
# ---------------------------------------------------------------------------------------------


def basic_words() -> Dict[str, List[str]]:
    """High-frequency words written from the grammar skill and general knowledge of Nepali."""
    text = {
        "pronoun_paradigm": """
            म मैले मलाई मेरो मेरी मेरा मसँग हामी हामीले हामीलाई हाम्रो हाम्री हाम्रा हामीसँग तँ तैँले तँलाई तेरो तेरी तेरा
            तँसँग तिमी तिमीले तिमीलाई तिम्रो तिम्री तिम्रा तिमीसँग तपाईं तपाईंले तपाईंलाई तपाईंको तपाईंकी तपाईंका तपाईंसँग
            ऊ उसले उसलाई उसको उसकी उसका ऊसँग उससँग उनी उनले उनलाई उनको उनकी उनका उनीसँग उहाँ उहाँले उहाँलाई उहाँको उहाँकी
            उहाँका उहाँसँग यो यसले यसलाई यसको यससँग त्यो त्यसले त्यसलाई त्यसको त्यससँग को कसले कसलाई कसको कससँग जो जसले
            जसलाई जसको जससँग यी ती यिनी तिनी यिनीहरू तिनीहरू उनीहरू हामीहरू तिमीहरू उहाँहरू आफू आफ्नो आफ्नी आफ्ना आफैँ
            हजुर कोही केही सबै अरू हरेक प्रत्येक के कुन कस्तो कस्ता कस्ती कति यति त्यति जति उति
        """,
        "particles_conjunctions_adverbs": """
            र तर अनि वा तथा या अथवा किनभने किनकि यदि भने कि ताकि यद्यपि तथापि जब तब अब जहाँ त्यहाँ यहाँ कहाँ कहिले जहिले
            अहिले पहिले पछि आज भोलि हिजो पर्सि अस्ति सधैँ कहिलेकाहीँ कहिल्यै फेरि अझै अझ पनि नै त पो रे नि है मात्र मात्रै
            खै ल लौ न क्यारे होला किन कसरी यसरी त्यसरी जसरी धेरै थोरै अलि अलिक अलिकति निकै एकदम साह्रै बिस्तारै छिटो ढिलो
            माथि तल अगाडि पछाडि भित्र बाहिर नजिक टाढा वरिपरि सँगै अघि बरु झन् झन्डै लगभग केवल पक्कै शायद सायद हो होइन
            हुन्न अँ अहँ ओहो आहा छि
        """,
        "postpositions": """
            ले लाई को का की मा बाट देखि सम्म सँग सित तिर भन्दा द्वारा प्रति लागि निम्ति बारे बारेमा अनुसार अन्तर्गत बमोजिम
            बाहेक सहित समेत बिना विना जस्तो जस्तै जस्ता झैँ भरि मध्ये मार्फत लगायत विरुद्ध सम्बन्धी
        """,
        "numbers": """
            शून्य एक दुई तीन चार पाँच छ सात आठ नौ दस एघार बाह्र तेह्र चौध पन्ध्र सोह्र सत्र अठार उन्नाइस बीस
            एक्काइस बाइस तेइस चौबीस पच्चीस छब्बीस सत्ताइस अट्ठाइस उनन्तीस तीस एकतीस बत्तीस तेत्तीस चौँतीस पैँतीस छत्तीस
            सैँतीस अठतीस उनन्चालीस चालीस एकचालीस बयालीस त्रिचालीस चवालीस पैँतालीस छयालीस सतचालीस अठचालीस उनन्चास पचास
            एकाउन्न बाउन्न त्रिपन्न चउन्न पचपन्न छपन्न सन्ताउन्न अन्ठाउन्न उनन्साठी साठी एकसट्ठी बयसट्ठी त्रिसट्ठी चौंसट्ठी
            पैंसट्ठी छयसट्ठी सतसट्ठी अठसट्ठी उनन्सत्तरी सत्तरी एकहत्तर बहत्तर त्रिहत्तर चौहत्तर पचहत्तर छयहत्तर सतहत्तर
            अठहत्तर उनासी असी एकासी बयासी त्रियासी चौरासी पचासी छयासी सतासी अठासी उनान्नब्बे नब्बे एकानब्बे बयानब्बे
            त्रियानब्बे चौरानब्बे पन्चानब्बे छयानब्बे सन्तानब्बे अन्ठानब्बे उनान्सय सय हजार लाख करोड अर्ब खर्ब
            पहिलो दोस्रो तेस्रो चौथो पाँचौँ छैटौँ सातौँ आठौँ नवौँ दसौँ आधा पौने सवा साढे डेढ अढाई
        """,
        "weekdays_months_seasons": """
            आइतबार सोमबार मङ्गलबार बुधबार बिहीबार शुक्रबार शनिबार बैशाख वैशाख जेठ असार साउन भदौ असोज कात्तिक मङ्सिर
            पुस पुष माघ फागुन चैत जनवरी फेब्रुअरी मार्च अप्रिल मे जुन जुलाई अगस्ट सेप्टेम्बर अक्टोबर नोभेम्बर डिसेम्बर
            वसन्त ग्रीष्म वर्षा शरद हेमन्त शिशिर गर्मी जाडो बिहान दिउँसो साँझ बेलुका राति दिन रात हप्ता महिना वर्ष साल
            बजे घन्टा मिनेट सेकेन्ड
        """,
        "kinship": """
            आमा बुबा बुवा बा दाजु दाइ दिदी भाइ बहिनी काका काकी मामा माइजू फुपू फुपाजु सानिमा सानीआमा ठूलोबुबा ठूलीआमा
            हजुरबुबा हजुरआमा बाजे बज्यै श्रीमान् श्रीमती पति पत्नी लोग्ने स्वास्नी छोरा छोरी नाति नातिनी पनाति भतिजा भतिजी
            भान्जा भान्जी ज्वाइँ बुहारी सासू ससुरा साला साली देवर नन्द भाउजू भिनाजु जेठाजु आमाजू जेठान देउरानी जेठानी
            सम्धी सम्धिनी परिवार आफन्त नातेदार
        """,
    }
    groups = {name: words.split() for name, words in text.items()}

    paradigm: List[str] = []
    for infinitive in ("गर्नु", "पढ्नु", "लेख्नु", "भन्नु", "बस्नु", "हेर्नु"):
        stem = infinitive[:-2]
        body = stem[:-1]
        paradigm += [infinitive, stem + "न", stem + "ने", body + "ेको", body + "ेका", body + "ेकी", body + "ेर",
                     stem + "दै"]
        paradigm += [stem + t for t in ("छु", "छौँ", "छस्", "छौ", "छ", "छे", "छन्", "छिन्", "थ्यो", "थे", "थिन्",
                                        "नेछु", "नेछौँ", "नेछ", "नेछन्")]
        paradigm += [body + t for t in ("ेँ", "े", "िन्", "िस्", "ेन", "ेनन्")]
        paradigm += [stem + t for t in ("दैन", "दिनँ", "दैनौँ", "दैनन्")]
        paradigm += [infinitive + t for t in ("हुन्छ", "भयो", "होस्", "पर्छ")]
    paradigm += """
        हुनु हुन हुने भएको भएर हुँदै हुन्छ हुन्छु हुन्छन् हुँदैन भयो भए छ छु छन् छौ छौँ थियो थिए थिएँ छैन छैनन् हो होइन हुन् हुँ
        जानु जान जाने गएको गएर जाँदै जान्छ जान्छु जान्छौँ जान्छन् जाँदैन गयो गए गएँ जाऊ जाउँ जानुहोस्
        आउनु आउन आउने आएको आएर आउँदै आउँछ आउँछु आउँछौँ आउँछन् आउँदैन आयो आए आएँ आऊ आउनुहोस्
        खानु खान खाने खाएको खाएर खाँदै खान्छ खान्छु खान्छन् खाँदैन खायो खाए खाएँ खाऊ खानुहोस्
        दिनु दिन दिने दिएको दिएर दिँदै दिन्छ दिन्छु दिन्छन् दिँदैन दियो दिए दिएँ देऊ दिनुहोस्
        लिनु लिन लिने लिएको लिएर लिँदै लिन्छ लिन्छु लिन्छन् लिँदैन लियो लिए लिएँ लेऊ लिनुहोस्
        गर्\u200dयो गर्\u200dयौँ पर्\u200dयो गरौँ पढौँ
    """.split()
    groups["core_verb_paradigms"] = list(dict.fromkeys(paradigm))
    return groups


# ---------------------------------------------------------------------------------------------
# Audit
# ---------------------------------------------------------------------------------------------


def write_tsv(path: Path, header: Sequence[str], rows: Iterable[Sequence[Any]]) -> int:
    count = 0
    with path.open("w", encoding="utf-8", newline="\n") as handle:
        handle.write("\t".join(header) + "\n")
        for row in rows:
            handle.write("\t".join(str(v).replace("\t", " ").replace("\n", " ") for v in row) + "\n")
            count += 1
    return count


def bucket(value: int, edges: Sequence[int]) -> str:
    previous = None
    for edge in edges:
        if value <= edge:
            return f"<={edge}" if previous is None else f"{previous + 1}..{edge}"
        previous = edge
    return f">{edges[-1]}"


def audit_source(source: Source, infinitives: Optional[Set[str]] = None) -> Tuple[Dict[str, Any], List[Tuple], List[Tuple]]:
    """Per-source counts, plus malformed rows and duplicate rows."""
    raws = [e.text for e in source.entries]
    if source.kind == "aliases":
        keys = [f"{e.group}\t{e.text}" for e in source.entries]
    elif source.kind == "rules":
        keys = [f"{e.group}\t{e.text}" for e in source.entries]
    else:
        keys = raws
    exact = Counter(keys)
    nfc = Counter(unicodedata.normalize("NFC", k) for k in keys)
    words = source.words()
    malformed_rows: List[Tuple] = []
    reasons: Counter = Counter()
    for word in sorted(words):
        found = malformed_reasons(word)
        if found:
            reasons.update(found)
            malformed_rows.append((source.name, word, ",".join(found)))
    bad = {row[1] for row in malformed_rows}
    valid = words - bad
    foreign: Counter = Counter()
    shapes: Counter = Counter()
    for word in valid:
        foreign.update(foreign_indicators(word, infinitives))
        shapes.update(shape_indicators(word))
    duplicate_rows: List[Tuple] = []
    if source.kind not in ("rules", "aliases", "auxiliary"):
        duplicate_rows = [(source.name, text, n) for text, n in sorted(exact.items()) if n > 1]
    non_devanagari_entries = sum(1 for t in raws if not has_devanagari(t))
    stats = {
        "kind": source.kind,
        "role": source.role,
        "licence": source.licence,
        "files": source.files,
        "notes": source.notes,
        "in_vocabulary_totals": source.in_vocabulary,
        "entries": len(source.entries),
        "unique_entries_raw": len(exact),
        "unique_entries_nfc": len(nfc),
        "exact_duplicate_entries": sum(n - 1 for n in exact.values()),
        "nfc_only_duplicate_entries": len(exact) - len(nfc),
        "entries_without_devanagari": non_devanagari_entries,
        "multiword_entries": sum(1 for t in raws if len(t.split()) > 1),
        "unique_words": len(words),
        "structurally_valid_words": len(valid),
        "malformed_words": len(bad),
        "malformed_by_reason": dict(sorted(reasons.items())),
        "foreign_indicators": dict(sorted(foreign.items())),
        "shape_indicators": dict(sorted(shapes.items())),
    }
    return stats, malformed_rows, duplicate_rows


def noise_samples(sources: Dict[str, Source], out_dir: Path, size: int, seed: int) -> Dict[str, Dict[str, int]]:
    """Seeded uniform samples of each population, for reading by a person."""
    akd = sources["akd_shipped"].entries
    mpp = sources["mpp_base_tsv"].entries
    populations: Dict[str, List[str]] = {
        "mpp_root_or_curated": [e.text for e in mpp if e.group == "root_or_curated"],
        "mpp_affix_expanded": [e.text for e in mpp if e.group == "affix_expanded"],
        "akd_ranked": [e.text for e in akd if not e.flags & 4],
        "akd_floor": [e.text for e in akd if e.flags & 4],
    }
    for name in ("ext_headwords", "ext_definition_words", "ext_mwe", "leipzig_freq", "kotlin_lexicon",
                 "kotlin_aliases", "leipzig_bigrams", "emoji_keywords", "voice_boundary_rules"):
        if name in sources:
            populations[name] = [e.text for e in sources[name].entries]
    sample_dir = out_dir / "samples"
    sample_dir.mkdir(exist_ok=True)
    meta: Dict[str, Dict[str, int]] = {}
    for name in sorted(populations):
        items = sorted(set(populations[name]))
        chosen = random.Random(f"{seed}:{name}").sample(items, min(size, len(items)))
        write_tsv(sample_dir / f"{name}.tsv", ("n", "entry"), ((i + 1, w) for i, w in enumerate(chosen)))
        meta[name] = {"population": len(items), "sample": len(chosen), "seed": seed}
    return meta


def run_audit(root: Path, out_dir: Path, sample_size: int = DEFAULT_SAMPLE_SIZE,
              seed: int = DEFAULT_SEED) -> Dict[str, Any]:
    out_dir.mkdir(parents=True, exist_ok=True)
    sources = load_sources(root)
    words_by_source = {name: src.words() for name, src in sources.items()}
    vocabulary_names = [n for n, s in sources.items() if s.in_vocabulary]
    all_words: Set[str] = set().union(*(words_by_source[n] for n in vocabulary_names))
    bad_words = {w for w in all_words if malformed_reasons(w)}
    valid_words = all_words - bad_words
    runtime_words = words_by_source["akd_shipped"] | words_by_source["kotlin_lexicon"]

    akd = {e.text: e for e in sources["akd_shipped"].entries}
    mpp = {canonical(e.text): e for e in sources["mpp_base_tsv"].entries}
    counts: Counter = Counter()
    for e in sources["leipzig_freq"].entries:
        counts[canonical(e.text)] += e.freq or 0
    starter_freq: Dict[str, List[Tuple[int, str]]] = defaultdict(list)
    for e in sources["kotlin_lexicon"].entries:
        starter_freq[canonical(e.text)].append((e.freq or 1, e.group))
    headwords = words_by_source["ext_headwords"]

    source_names = list(sources)
    membership: Dict[str, List[str]] = defaultdict(list)
    for name in source_names:
        for word in words_by_source[name]:
            membership[word].append(name)

    def sources_of(word: str) -> str:
        return ",".join(membership.get(word, ()))

    report: Dict[str, Any] = {"schema_version": SCHEMA_VERSION}
    inputs = sorted({f for s in sources.values() for f in s.files})
    report["inputs_sha256"] = {f: hashlib.sha256((root / f).read_bytes()).hexdigest() for f in inputs}

    listed_infinitive_sources = words_by_source["ext_headwords"] | set(mpp) | words_by_source["kotlin_lexicon"]
    infinitives = {w for w in listed_infinitive_sources
                   if w.endswith("नु") and base_letters(w) >= 2 and not malformed_reasons(w)}

    # Per source
    malformed_rows: List[Tuple] = []
    duplicate_rows: List[Tuple] = []
    report["sources"] = {}
    for name, source in sources.items():
        stats, bad_rows, dup_rows = audit_source(source, infinitives)
        words = words_by_source[name]
        stats["words_with_corpus_count"] = sum(1 for w in words if w in counts)
        stats["words_without_corpus_count"] = sum(1 for w in words if w not in counts)
        stats["words_not_in_shipped_akd"] = sum(1 for w in words if w not in akd)
        report["sources"][name] = stats
        malformed_rows.extend(bad_rows)
        duplicate_rows.extend(dup_rows)

    write_tsv(out_dir / "malformed.tsv", ("source", "word", "reasons"), malformed_rows)
    write_tsv(out_dir / "duplicates.tsv", ("source", "entry", "occurrences"), duplicate_rows)

    # Overlap
    report["overlap"] = {
        "sources": source_names,
        "shared_words": [[len(words_by_source[a] & words_by_source[b]) for b in source_names] for a in source_names],
        "only_in_source": {
            a: len(words_by_source[a] - set().union(*(words_by_source[b] for b in vocabulary_names if b != a)))
            for a in vocabulary_names if a != "akd_shipped"
        },
    }

    # Unicode variants over raw strings of every source
    raw_forms: Dict[str, Dict[str, Set[str]]] = defaultdict(lambda: defaultdict(set))
    for name, source in sources.items():
        for e in source.entries:
            for token in e.text.split():
                if has_devanagari(token):
                    raw_forms[variant_key(token)][token].add(name)
    variant_rows: List[Tuple] = []
    variant_counts: Counter = Counter()
    for key in sorted(raw_forms):
        forms = sorted(raw_forms[key])
        for i, a in enumerate(forms):
            for b in forms[i + 1:]:
                kinds = variant_types(a, b)
                variant_counts.update(kinds)
                variant_rows.append((
                    ",".join(kinds), a, b, " ".join(f"{ord(c):04X}" for c in a), " ".join(f"{ord(c):04X}" for c in b),
                    ",".join(sorted(raw_forms[key][a])), ",".join(sorted(raw_forms[key][b])),
                    int(canonical(a) != canonical(b)),
                ))
    write_tsv(out_dir / "unicode_variants.tsv",
              ("types", "a", "b", "a_code_points", "b_code_points", "a_sources", "b_sources",
               "runtime_treats_as_different"), variant_rows)
    report["unicode_variants"] = {
        "pairs": len(variant_rows),
        "pairs_the_runtime_treats_as_different": sum(row[7] for row in variant_rows),
        "by_type": dict(sorted(variant_counts.items())),
    }

    # Spelling pairs
    pairs = spelling_pairs(valid_words, infinitives)
    pair_rows = []
    pair_summary: Dict[str, Counter] = defaultdict(Counter)
    for kind, a, b, decision in pairs:
        pair_summary[kind]["total"] += 1
        pair_summary[kind][decision.status] += 1
        fa, fb = akd.get(a), akd.get(b)
        both_shipped = fa is not None and fb is not None
        pair_summary[kind]["both_in_shipped_akd"] += int(both_shipped)
        pair_rows.append((
            kind, a, b, decision.preferred, decision.status, decision.rule,
            fa.freq if fa else "", fb.freq if fb else "", counts.get(a, 0), counts.get(b, 0),
            sources_of(a), sources_of(b),
        ))
    write_tsv(out_dir / "variant_pairs.tsv",
              ("class", "a", "b", "preferred", "status", "rule", "a_akd_freq", "b_akd_freq", "a_corpus_count",
               "b_corpus_count", "a_sources", "b_sources"), pair_rows)
    report["spelling_pairs"] = {k: dict(sorted(v.items())) for k, v in sorted(pair_summary.items())}
    report["spelling_pairs_total"] = len(pair_rows)
    report["spelling_rules_fired"] = dict(sorted(Counter(
        d.rule for _, _, _, d in pairs if d.rule).items()))

    # Foreign indicators
    foreign_rows = []
    for word in sorted(valid_words):
        found = foreign_indicators(word, infinitives)
        if found:
            e = akd.get(word)
            foreign_rows.append((word, ",".join(found), e.freq if e else "", counts.get(word, 0), sources_of(word)))
    write_tsv(out_dir / "foreign_indicators.tsv",
              ("word", "indicators", "akd_freq", "corpus_count", "sources"), foreign_rows)
    report["foreign_indicators"] = {
        "words": len(foreign_rows),
        "by_indicator": dict(sorted(Counter(i for r in foreign_rows for i in r[1].split(",")).items())),
        "words_with_corpus_count": sum(1 for r in foreign_rows if r[3]),
    }

    redundant = redundant_entries(set(akd) - bad_words, infinitives, headwords)
    write_tsv(out_dir / "redundant_inflections.tsv",
              ("word", "root", "suffixes_or_form", "kind", "confidence", "akd_freq", "corpus_count", "sources"),
              ((w, r, s, k, c, akd[w].freq, counts.get(w, 0), sources_of(w)) for w, r, s, k, c in redundant))
    report["redundancy"] = {
        "population": "shipped AKD words that are structurally valid",
        "population_size": len(set(akd) - bad_words),
        "infinitives_used": len(infinitives),
        "redundant_entries": len(redundant),
        "by_kind": dict(sorted(Counter(r[3] for r in redundant).items())),
        "by_confidence": dict(sorted(Counter(r[4] for r in redundant).items())),
        "by_first_suffix": dict(Counter(r[2].split("+")[0] for r in redundant if r[3] == "nominal").most_common(20)),
    }

    # Evidence and frequency
    no_evidence = [(w, akd[w].freq, akd[w].flags, sources_of(w)) for w in sorted(akd) if w not in counts]
    write_tsv(out_dir / "no_evidence.tsv", ("word", "akd_freq", "akd_flags", "sources"), no_evidence)
    attested = [e for w, e in akd.items() if w in counts]
    floor = LEGACY_FLOOR_FREQUENCY
    unattested_high = [w for w, f, _, _ in no_evidence if f >= 400]
    report["frequency"] = {
        "shipped_words": len(akd),
        "with_corpus_count": len(attested),
        "without_corpus_count": len(no_evidence),
        "at_floor_frequency": sum(1 for e in akd.values() if e.freq == floor),
        "floor_frequency": floor,
        "without_corpus_count_but_frequency_400_or_more": len(unattested_high),
        "attested_words_ranked_below_400": sum(1 for e in attested if e.freq < 400),
        "akd_frequency_histogram": dict(sorted(Counter(
            bucket(e.freq, (35, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000)) for e in akd.values()).items())),
        "akd_top_frequency_values": [list(x) for x in Counter(e.freq for e in akd.values()).most_common(10)],
        "distinct_akd_frequency_values": len({e.freq for e in akd.values()}),
        "corpus_count_histogram": dict(sorted(Counter(
            bucket(c, (1, 4, 9, 99, 999)) for c in counts.values()).items())),
        "no_evidence_by_source": {
            n: sum(1 for w in words_by_source[n] if w not in counts) for n in vocabulary_names
        },
        "definition_only_words": len(words_by_source["ext_definition_words"] - headwords - set(mpp)),
        "definition_only_words_with_corpus_count": sum(
            1 for w in words_by_source["ext_definition_words"] - headwords - set(mpp) if w in counts),
    }

    # Conflicts
    conflicts: List[Tuple] = []
    for word, seen in sorted(starter_freq.items()):
        freqs = sorted({f for f, _ in seen})
        if len(freqs) > 1:
            conflicts.append(("starter_listed_with_two_frequencies", word,
                              ";".join(f"{g}={f}" for f, g in seen), ""))
        if word not in akd:
            conflicts.append(("starter_word_not_in_shipped_akd", word, max(freqs), ""))
        elif akd[word].freq == LEGACY_FLOOR_FREQUENCY:
            conflicts.append(("starter_word_at_akd_floor", word, max(freqs), akd[word].freq))
        elif abs(max(freqs) - akd[word].freq) >= 300:
            conflicts.append(("starter_and_akd_frequency_differ_by_300", word, max(freqs), akd[word].freq))
    for word, e in sorted(akd.items()):
        if counts.get(word, 0) >= 100 and e.freq < 200:
            conflicts.append(("frequent_in_corpus_but_ranked_low", word, counts[word], e.freq))
        entry = mpp.get(word)
        if entry is not None and entry.flags != (e.flags & 3):
            conflicts.append(("flags_differ_between_tsv_and_akd", word, entry.flags, e.flags))
    for word in sorted(set(mpp) - set(akd)):
        conflicts.append(("mpp_word_lost_in_akd", word, mpp[word].freq, ""))
    alias_targets: Dict[str, List[str]] = defaultdict(list)
    for e in sources["kotlin_aliases"].entries:
        alias_targets[canonical(e.text)].append(e.group)
    for word, keys in sorted(alias_targets.items()):
        if word not in akd and word not in starter_freq:
            conflicts.append(("alias_target_in_no_lexicon", word, ",".join(sorted(keys)[:5]), ""))
    write_tsv(out_dir / "conflicts.tsv", ("type", "word", "value_a", "value_b"), conflicts)
    report["conflicts"] = dict(sorted(Counter(c[0] for c in conflicts).items()))

    # Boundaries
    boundary_rows: List[Tuple] = []
    for name in ("akd_shipped", "kotlin_lexicon"):
        for word in sorted(words_by_source[name] - bad_words):
            fault = glued_word(word, valid_words)
            if fault:
                boundary_rows.append((name, fault[0], word, fault[1], int(word in headwords), counts.get(word, 0)))
    for name in ("ext_mwe", "leipzig_bigrams", "kotlin_bigrams", "kotlin_trigrams"):
        seen: Set[Tuple[str, str]] = set()
        for e in sources[name].entries:
            for fault, pair in split_phrase(sources[name].tokens(e.text)):
                if (fault, pair) not in seen:
                    seen.add((fault, pair))
                    boundary_rows.append((name, fault, e.text, pair, "", ""))
    write_tsv(out_dir / "boundaries.tsv",
              ("source", "fault", "entry", "suggestion_or_pair", "is_headword", "corpus_count"), boundary_rows)
    report["boundaries"] = {
        "by_source_and_fault": dict(sorted(Counter(f"{r[0]}:{r[1]}" for r in boundary_rows).items())),
        "mwe_entries": len(sources["ext_mwe"].entries),
        "hyphenated_words_in_akd": sum(1 for w in akd if "-" in w),
        "akd_words_with_space": sum(1 for w in akd if " " in w),
    }

    # Missing basics
    missing_rows: List[Tuple] = []
    basics_report: Dict[str, Any] = {}
    lookup_sets = {"akd": set(akd), "mpp": set(mpp), "starter": words_by_source["kotlin_lexicon"]}
    recognisable_roots = set(akd)
    verb_universe: Set[str] = set()
    for infinitive in infinitives:
        verb_universe |= verb_forms(infinitive)
    for category, listed in basic_words().items():
        missing_shipped = []
        for raw in listed:
            word = canonical(raw)
            if word in runtime_words:
                continue
            by_rule = bool(nominal_analysis(word, recognisable_roots)) or word in verb_universe
            missing_shipped.append(word)
            missing_rows.append((category, word, int(word in lookup_sets["mpp"]), int(by_rule), counts.get(word, 0)))
        basics_report[category] = {
            "checked": len(listed),
            "absent_from_runtime_lexicon": len(missing_shipped),
            "absent_from_mpp_base": sum(1 for w in listed if canonical(w) not in lookup_sets["mpp"]),
            "absent_from_starter": sum(1 for w in listed if canonical(w) not in lookup_sets["starter"]),
            "missing": missing_shipped,
        }
    write_tsv(out_dir / "missing_basics.tsv",
              ("category", "word", "in_mpp_base", "recognisable_by_rule", "corpus_count"), missing_rows)
    report["missing_basics"] = basics_report

    # Per-word table for the cleaning pipeline
    write_tsv(out_dir / "words.tsv", ("word", "akd_freq", "akd_flags", "corpus_count", "malformed", "sources"), (
        (w, akd[w].freq if w in akd else "", akd[w].flags if w in akd else "", counts.get(w, 0),
         ",".join(malformed_reasons(w)) if w in bad_words else "", sources_of(w))
        for w in sorted(all_words)
    ))

    report["overall"] = {
        "vocabulary_sources": vocabulary_names,
        "entries_all_sources": sum(len(s.entries) for s in sources.values()),
        "unique_words_vocabulary_sources": len(all_words),
        "structurally_valid_words": len(valid_words),
        "malformed_words": len(bad_words),
        "runtime_lexicon_words": len(runtime_words),
        "runtime_structurally_valid_words": len(runtime_words - bad_words),
        "valid_words_without_corpus_count": sum(1 for w in valid_words if w not in counts),
    }
    report["voice_model_tokenizer_pieces"] = None
    tokenizer = root / "app/src/shrota/assets/voice/shrota/tokenizer.json"
    if tokenizer.is_file():
        report["voice_model_tokenizer_pieces"] = len(json.loads(tokenizer.read_text(encoding="utf-8"))["pieces"])
    report["samples"] = noise_samples(sources, out_dir, sample_size, seed)

    (out_dir / "audit.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=1, sort_keys=True) + "\n", encoding="utf-8")
    return report


def default_output_dir() -> Path:
    base = os.environ.get("AKSHAR_LING_DATA")
    data = Path(base) if base else Path.home() / "data" / ".akshar-ling-data"
    return data / "reports" / "audit"


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--repo-root", type=Path, default=_PIPELINE_DIR.parent.parent)
    parser.add_argument("--output-dir", type=Path, default=default_output_dir(),
                        help="must be outside the repository (default: %(default)s)")
    parser.add_argument("--sample-size", type=int, default=DEFAULT_SAMPLE_SIZE)
    parser.add_argument("--seed", type=int, default=DEFAULT_SEED)
    return parser.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    root = args.repo_root.resolve()
    out_dir = args.output_dir.resolve()
    if out_dir == root or root in out_dir.parents:
        print("error: --output-dir must be outside the repository", file=sys.stderr)
        return 2
    report = run_audit(root, out_dir, args.sample_size, args.seed)
    overall = report["overall"]
    print(f"[audit] {overall['unique_words_vocabulary_sources']} unique words, "
          f"{overall['structurally_valid_words']} structurally valid, "
          f"{report['spelling_pairs_total']} spelling pairs, "
          f"{report['redundancy']['redundant_entries']} redundant entries")
    print(f"[audit] report written to {out_dir}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
