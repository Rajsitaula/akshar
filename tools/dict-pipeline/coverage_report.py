#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Measure how much of a Nepali text the shipped Akshar vocabulary covers.

The script only tokenises and counts. Whether a word is known is decided by the app's own Kotlin
code, through the ``word-coverage`` subcommand of ``AksharBenchmarkCli`` (lexicon plus morphology,
loaded from a ``.akd`` file exactly as the app loads it). Two definitions come back for each word:

``decoder``  what the voice decoder asks (``ShrotaCoreLexicon.contains``). The headline figure.
``typing``   what the text stage and the conservative corrector ask (``NepaliWordForms.isKnown``).
             It accepts more inflections.

Tokenisation (the word as the keyboard sees it):

1. Unicode NFC. BOM, ZWSP, word joiner and soft hyphen are deleted.
2. A token is a run of Devanagari letters, signs, digits and joiners, a run of Latin letters, or
   a run of ASCII digits. Everything else separates tokens: white space, danda (। ॥), the
   abbreviation sign (॰), hyphens and dashes, apostrophes and all other punctuation.
3. A token with any digit (``२०७७``, ``१२औँ``) is a number; a Latin token is Latin. Neither is
   judged against the Nepali vocabulary; both are counted.
4. In a Devanagari word, ZWNJ and ZWJ are removed, except the ZWJ of the eyelash ra (``र्‍``),
   which tells ``गर्‍यो`` from a reph. This is ``NepaliWordForms.lookupKey``.

Nothing else is repaired: a legacy fake vowel such as ``अा`` stays as it is and counts as
unknown, because the app would not know it either.

A *unit* is one record of a source (one corpus sentence, one benchmark reference, one sentence of
a wiki page). ``units with an unknown word`` is the share of units holding at least one.

With ``--variants`` the tool also asks, for every unknown word seen at least
``--variants-min-count`` times, whether changing one spelling feature gives a known word. The rules
are in :func:`spelling_neighbours`. A known neighbour is a candidate for a spelling-variant or
correction rule, not proof that the two are the same word (``दिन`` and ``दीन`` differ too).

Sources are given as ``name=kind:path``:

``text:FILE``        one unit per line
``leipzig:PATH``     a Leipzig ``*-sentences.txt`` file, or the ``.tar.gz`` archive holding it
``jsonl:FIELD:FILE`` one unit per JSON line, the text in FIELD
``tsv:N:FILE``       one unit per line, the text in column N (first column is 0)
``wiki:FILE``        a MediaWiki ``pages-articles`` XML dump (``.bz2`` or plain), main pages only

Words of a source named with ``--diagnostic`` (benchmark references) are reported separately and
must never be imported into a dictionary, a language model or a rule.

Example::

    python3 tools/dict-pipeline/coverage_report.py \\
        --classpath core.jar:kotlinx-serialization-json.jar:...:kotlin-stdlib.jar \\
        --source leipzig=leipzig:/data/nep_news_2020_100K.tar.gz \\
        --source fleurs_test=tsv:2:/data/fleurs/test.tsv --diagnostic fleurs_test \\
        --out-dir /data/reports/coverage
"""

from __future__ import annotations

import argparse
import bz2
import hashlib
import io
import json
import os
import re
import subprocess
import sys
import tarfile
import tempfile
import unicodedata
import xml.etree.ElementTree as ElementTree
from collections import Counter
from pathlib import Path
from typing import (Any, Callable, Dict, Iterable, Iterator, List, Mapping, NamedTuple, Optional,
                    Sequence, Tuple)

SCHEMA = "akshar.coverage/1"
DEFAULT_AKD = "app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd"
CLI_CLASS = "org.akshar.linguistics.benchmark.AksharBenchmarkCli"
DEFINITIONS = ("decoder", "typing")
HOW = ("lexicon", "morphology", "offensive", "unknown")

ZWNJ = "\u200c"
ZWJ = "\u200d"
VIRAMA = "\u094d"
RA = "\u0930"
_DELETE = {ord(c): None for c in "\ufeff\u200b\u2060\u00ad"}
_DIGITS = "0-9\u0966-\u096f"
_TOKEN = re.compile(
    "[\u0900-\u0963\u0966-\u096f\u0971-\u097f\u200c\u200d0-9]+"
    "|[A-Za-z\u00c0-\u024f]+[0-9]*[A-Za-z\u00c0-\u024f]*"
)
_DIGIT = re.compile("[" + _DIGITS + "]")


class Token(NamedTuple):
    kind: str  # "word", "number" or "latin"
    text: str


def lookup_key(word: str) -> str:
    """Remove the joiners that only change the shape of a conjunct; keep the eyelash ra ZWJ."""
    if ZWJ not in word and ZWNJ not in word:
        return word
    out: List[str] = []
    for i, c in enumerate(word):
        if c == ZWNJ:
            continue
        if c == ZWJ and not (i >= 2 and word[i - 1] == VIRAMA and word[i - 2] == RA
                             and i + 1 < len(word)):
            continue
        out.append(c)
    return "".join(out)


def tokenize(text: str) -> List[Token]:
    """Tokens of ``text`` as described in the module documentation."""
    tokens: List[Token] = []
    for match in _TOKEN.finditer(unicodedata.normalize("NFC", text.translate(_DELETE))):
        piece = match.group(0)
        if _DIGIT.search(piece):
            tokens.append(Token("number", piece))
        elif "\u0900" <= piece[0] <= "\u097f" or piece[0] in (ZWJ, ZWNJ):
            word = lookup_key(piece)
            if word:
                tokens.append(Token("word", word))
        else:
            tokens.append(Token("latin", piece))
    return tokens


# Spelling neighbours ---------------------------------------------------------------------------

VARIANT_RULES = ("nasal_letter", "chandrabindu", "vowel_length", "ba_va", "sibilant",
                 "final_halanta")
_ANUSVARA = "\u0902"
_CANDRABINDU = "\u0901"
# The nasal letter that ``ं`` stands for before each stop (पञ्चम वर्ण).
_NASAL_BEFORE = {stop: nasal for nasal, stops in
                 (("ङ", "कखगघ"), ("ञ", "चछजझ"), ("ण", "टठडढ"), ("न", "तथदध"), ("म", "पफबभ"))
                 for stop in stops}
_SWAPS = {
    "chandrabindu": {_ANUSVARA: (_CANDRABINDU,), _CANDRABINDU: (_ANUSVARA,)},
    "vowel_length": {"ि": ("ी",), "ी": ("ि",), "ु": ("ू",), "ू": ("ु",),
                     "इ": ("ई",), "ई": ("इ",), "उ": ("ऊ",), "ऊ": ("उ",)},
    "ba_va": {"ब": ("व",), "व": ("ब",)},
    "sibilant": {"श": ("स", "ष"), "ष": ("स", "श"), "स": ("श", "ष")},
}


def spelling_neighbours(word: str) -> List[Tuple[str, str]]:
    """``(rule, variant)`` pairs: every writing of ``word`` with exactly one feature changed."""
    found: List[Tuple[str, str]] = []
    for i, char in enumerate(word):
        head, rest = word[:i], word[i + 1:]
        for rule, table in _SWAPS.items():
            found.extend((rule, head + other + rest) for other in table.get(char, ()))
        following = word[i + 1:i + 2]
        if char == _ANUSVARA and following in _NASAL_BEFORE:
            found.append(("nasal_letter", head + _NASAL_BEFORE[following] + VIRAMA + rest))
        after = word[i + 2:i + 3]
        if following == VIRAMA and after in _NASAL_BEFORE and _NASAL_BEFORE[after] == char:
            found.append(("nasal_letter", head + _ANUSVARA + word[i + 2:]))
    if len(word) > 1 and word.endswith(VIRAMA):
        found.append(("final_halanta", word[:-1]))
    elif word and "\u0915" <= word[-1] <= "\u0939":
        found.append(("final_halanta", word + VIRAMA))
    return found


# Sources ---------------------------------------------------------------------------------------

class Source(NamedTuple):
    name: str
    kind: str
    path: str
    field: str
    diagnostic: bool


def parse_source(spec: str, diagnostic: Iterable[str] = ()) -> Source:
    name, sep, rest = spec.partition("=")
    kind, sep2, tail = rest.partition(":")
    if not name or not sep or not sep2 or kind not in ("text", "leipzig", "jsonl", "tsv", "wiki"):
        raise ValueError(f"source must be name=kind:path, got {spec!r}")
    field = ""
    if kind in ("jsonl", "tsv"):
        field, sep3, tail = tail.partition(":")
        if not sep3 or not field or (kind == "tsv" and not field.isdigit()):
            raise ValueError(f"{kind} sources are name={kind}:FIELD:path, got {spec!r}")
    if not tail:
        raise ValueError(f"source without a path: {spec!r}")
    return Source(name, kind, tail, field, name in set(diagnostic))


def _text_lines(path: str) -> Iterator[str]:
    opener = bz2.open if path.endswith(".bz2") else open
    with opener(path, "rt", encoding="utf-8", errors="replace", newline="\n") as handle:
        for line in handle:
            yield line.rstrip("\r\n")


def _leipzig_lines(path: str) -> Iterator[str]:
    if path.endswith((".tar.gz", ".tgz")):
        with tarfile.open(path, "r:gz") as archive:
            found = False
            for member in archive:
                if member.isfile() and member.name.endswith("-sentences.txt"):
                    found = True
                    stream = archive.extractfile(member)
                    assert stream is not None
                    for line in io.TextIOWrapper(stream, encoding="utf-8", errors="replace",
                                                 newline="\n"):
                        yield line.rstrip("\r\n")
            if not found:
                raise ValueError(f"{path}: no *-sentences.txt member")
    else:
        yield from _text_lines(path)


_COMMENT = re.compile(r"<!--.*?-->", re.S)
_REF = re.compile(r"<ref[^>/]*/>|<ref[^>]*>.*?</ref>", re.S | re.I)
_BLOCK = re.compile(r"<(math|gallery|pre|code|source|syntaxhighlight|timeline|score)\b.*?</\1>",
                    re.S | re.I)
_TAG = re.compile(r"<[^<>]*>")
_TEMPLATE = re.compile(r"\{\{[^{}]*\}\}")
_TABLE = re.compile(r"\{\|(?:(?!\{\|).)*?\|\}", re.S)
_FILE_LINK = re.compile(r"\[\[(?:[Ff]ile|[Ii]mage|[Cc]ategory|चित्र|तस्बिर|तस्वीर|श्रेणी)\s*:"
                        r"(?:[^\[\]]|\[\[[^\[\]]*\]\])*\]\]")
_LINK = re.compile(r"\[\[(?:[^\[\]|]*\|)?([^\[\]|]*)\]\]")
_EXTERNAL = re.compile(r"\[(?:https?|ftp)://[^\s\]]*\s*([^\]]*)\]")
_URL = re.compile(r"(?:https?|ftp)://\S+")
_ENTITY = re.compile(r"&(?:[a-z]+|#\d+);", re.I)
_SENTENCE_END = re.compile(r"(?<=[।?!॥])\s+|\n+")


def strip_wikitext(text: str) -> str:
    """A rough plain text of one page: markup, templates, tables and references are dropped."""
    for pattern in (_COMMENT, _REF, _BLOCK):
        text = pattern.sub(" ", text)
    for pattern in (_TEMPLATE, _TABLE):
        previous = None
        while previous != text:
            previous = text
            text = pattern.sub(" ", text)
    text = _FILE_LINK.sub(" ", text)
    text = _LINK.sub(r"\1", text)
    text = _EXTERNAL.sub(r"\1", text)
    text = _URL.sub(" ", text)
    text = _TAG.sub(" ", text)
    text = _ENTITY.sub(" ", text)
    lines = []
    for line in text.split("\n"):
        line = line.strip().strip("=*#:;'").strip()
        if line and not line.startswith(("|", "!", "{", "}", "__")):
            lines.append(line.replace("'''", "").replace("''", ""))
    return "\n".join(lines)


def _wiki_units(path: str) -> Iterator[str]:
    """Sentences of the main-namespace pages that are not redirects."""
    opener = bz2.open if path.endswith(".bz2") else open
    with opener(path, "rb") as handle:
        namespace = ""
        redirect = False
        body = ""
        for event, element in ElementTree.iterparse(handle, events=("end",)):
            tag = element.tag.rsplit("}", 1)[-1]
            if tag == "ns":
                namespace = element.text or ""
            elif tag == "redirect":
                redirect = True
            elif tag == "text":
                body = element.text or ""
            elif tag == "page":
                if namespace == "0" and not redirect:
                    for sentence in _SENTENCE_END.split(strip_wikitext(body)):
                        if sentence.strip():
                            yield sentence.strip()
                namespace, redirect, body = "", False, ""
                element.clear()


def read_units(source: Source) -> Iterator[str]:
    """The text of every unit of ``source``, streamed."""
    if source.kind == "wiki":
        yield from _wiki_units(source.path)
        return
    lines = _leipzig_lines(source.path) if source.kind == "leipzig" else _text_lines(source.path)
    for line in lines:
        if not line.strip():
            continue
        if source.kind == "leipzig":
            head, sep, tail = line.partition("\t")
            yield tail if sep and head.isdigit() else line
        elif source.kind == "jsonl":
            value = json.loads(line).get(source.field)
            if value:
                yield str(value)
        elif source.kind == "tsv":
            columns = line.split("\t")
            if len(columns) <= int(source.field):
                raise ValueError(f"{source.path}: a line has no column {source.field}")
            yield columns[int(source.field)]
        else:
            yield line


# Asking the app's code -------------------------------------------------------------------------

class WordRow(NamedTuple):
    known: bool
    how: str
    flags: str
    frequency: int
    tier: str
    root: str
    suffix: str
    typing_known: bool
    ranked: bool


def parse_word_info(lines: Iterable[str]) -> Dict[str, WordRow]:
    """Rows written by ``AksharBenchmarkCli word-coverage``."""
    rows: Dict[str, WordRow] = {}
    header: Optional[List[str]] = None
    for line in lines:
        cells = line.rstrip("\r\n").split("\t")
        if header is None:
            header = cells
            if header[:3] != ["word", "known", "how"] or len(header) != 10:
                raise ValueError(f"unexpected word-coverage header: {header}")
            continue
        if len(cells) != len(header):
            raise ValueError(f"malformed word-coverage row: {line!r}")
        rows[cells[0]] = WordRow(cells[1] == "1", cells[2], cells[3], int(cells[4]), cells[5],
                                 cells[6], cells[7], cells[8] == "1", cells[9] == "1")
    return rows


Describer = Callable[[Sequence[str], str], Dict[str, WordRow]]


def jvm_describer(classpath: str, java: str = "java", heap: str = "-Xmx1g") -> Describer:
    """A describer that runs the Kotlin command once over the whole word list."""

    def describe(words: Sequence[str], akd: str) -> Dict[str, WordRow]:
        with tempfile.TemporaryDirectory(prefix="akshar-coverage-") as folder:
            words_file = Path(folder, "words.txt")
            out_file = Path(folder, "info.tsv")
            words_file.write_text("".join(w + "\n" for w in words), encoding="utf-8")
            subprocess.run(
                [java, heap, "-Dfile.encoding=UTF-8", "-cp", classpath, CLI_CLASS, "word-coverage",
                 "--ne-akd", akd, "--words", str(words_file), "--out", str(out_file)],
                check=True,
            )
            with out_file.open(encoding="utf-8", newline="\n") as handle:
                return parse_word_info(handle)

    return describe


# Counting --------------------------------------------------------------------------------------

class Counts(NamedTuple):
    units: int
    unique_units: int
    words: Counter
    unit_frequency: Counter
    numbers: int
    latin: int
    units_with_number: int
    units_with_latin: int


def count_source(source: Source) -> Counts:
    words: Counter = Counter()
    unit_frequency: Counter = Counter()
    seen = set()
    units = numbers = latin = with_number = with_latin = 0
    for text in read_units(source):
        tokens = tokenize(text)
        if not tokens:
            continue
        units += 1
        seen.add(hashlib.blake2b("\x1f".join(t.text for t in tokens).encode(),
                                 digest_size=12).digest())
        in_unit = [t.text for t in tokens if t.kind == "word"]
        words.update(in_unit)
        unit_frequency.update(set(in_unit))
        number_count = sum(t.kind == "number" for t in tokens)
        latin_count = sum(t.kind == "latin" for t in tokens)
        numbers += number_count
        latin += latin_count
        with_number += number_count > 0
        with_latin += latin_count > 0
    return Counts(units, len(seen), words, unit_frequency, numbers, latin, with_number, with_latin)


def units_with_unknown(source: Source, info: Dict[str, WordRow]) -> Dict[str, float]:
    """Second pass: for each definition, the number of units (and unique units) hit."""
    hits = dict.fromkeys(DEFINITIONS, 0)
    unique_hits = dict.fromkeys(DEFINITIONS, 0)
    seen = set()
    for text in read_units(source):
        tokens = tokenize(text)
        if not tokens:
            continue
        key = hashlib.blake2b("\x1f".join(t.text for t in tokens).encode(), digest_size=12).digest()
        fresh = key not in seen
        seen.add(key)
        rows = [info[t.text] for t in tokens if t.kind == "word"]
        for definition, unknown in (("decoder", any(not r.known for r in rows)),
                                    ("typing", any(not r.typing_known for r in rows))):
            hits[definition] += unknown
            unique_hits[definition] += unknown and fresh
    return {**hits, **{f"{d}_unique": unique_hits[d] for d in DEFINITIONS}}


def _ratio(part: float, whole: float) -> Optional[float]:
    return part / whole if whole else None


def summarise(counts: Counts, info: Dict[str, WordRow], hit: Dict[str, float]) -> Dict[str, Any]:
    """The figures of one source under one lexicon build."""
    tokens = sum(counts.words.values())
    types = len(counts.words)
    result: Dict[str, Any] = {
        "units": counts.units,
        "unique_units": counts.unique_units,
        "word_tokens": tokens,
        "word_types": types,
        "number_tokens": counts.numbers,
        "latin_tokens": counts.latin,
        "units_with_number": _ratio(counts.units_with_number, counts.units),
        "units_with_latin": _ratio(counts.units_with_latin, counts.units),
    }
    for definition in DEFINITIONS:
        attribute = "known" if definition == "decoder" else "typing_known"
        known_tokens = sum(n for w, n in counts.words.items() if getattr(info[w], attribute))
        known_types = sum(1 for w in counts.words if getattr(info[w], attribute))
        result[definition] = {
            "token_coverage": _ratio(known_tokens, tokens),
            "type_coverage": _ratio(known_types, types),
            "unknown_tokens": tokens - known_tokens,
            "unknown_types": types - known_types,
            "unknown_word_rate": _ratio(tokens - known_tokens, tokens),
            "units_with_unknown": _ratio(hit[definition], counts.units),
            "unique_units_with_unknown": _ratio(hit[f"{definition}_unique"], counts.unique_units),
        }
    result["how"] = {
        how: {"tokens": sum(n for w, n in counts.words.items() if info[w].how == how),
              "types": sum(1 for w in counts.words if info[w].how == how)}
        for how in HOW
    }
    result["lexicon_tiers"] = {
        tier: {"tokens": sum(n for w, n in counts.words.items()
                             if info[w].how == "lexicon" and info[w].tier == tier),
               "types": sum(1 for w in counts.words
                            if info[w].how == "lexicon" and info[w].tier == tier)}
        for tier in ("high", "mid", "low", "unranked")
    }
    return result


def ranked_unknown(counts: Counts, info: Dict[str, WordRow]) -> List[Tuple[str, int]]:
    """Words the decoder does not know, most frequent first, ties by word."""
    return sorted(((w, n) for w, n in counts.words.items() if not info[w].known),
                  key=lambda item: (-item[1], item[0]))


def compare(counts: Counts, old: Dict[str, WordRow], new: Dict[str, WordRow]) -> Dict[str, Any]:
    """Words whose decoder status differs between two lexicon builds."""
    gained = sorted(((w, n) for w, n in counts.words.items() if new[w].known and not old[w].known),
                    key=lambda item: (-item[1], item[0]))
    lost = sorted(((w, n) for w, n in counts.words.items() if old[w].known and not new[w].known),
                  key=lambda item: (-item[1], item[0]))
    return {"newly_known": gained, "newly_unknown": lost}


def known_neighbours(counted: Mapping[str, Counts], akd: str, info: Dict[str, WordRow],
                     describe: Describer, min_count: int
                     ) -> Dict[str, List[Tuple[str, str]]]:
    """For each frequent unknown word, the one-feature respellings that the app knows."""
    frequent = sorted({w for c in counted.values() for w, n in c.words.items()
                       if n >= min_count and not info[w].known})
    neighbours = {w: spelling_neighbours(w) for w in frequent}
    asked = sorted({v for pairs in neighbours.values() for _, v in pairs if v not in info})
    answers = {**info, **(describe(asked, akd) if asked else {})}
    missing = [v for v in asked if v not in answers]
    if missing:
        raise ValueError(f"{akd}: no answer for {len(missing)} respellings, first {missing[0]!r}")
    return {w: [(rule, v) for rule, v in pairs if answers[v].known]
            for w, pairs in neighbours.items()}


def variant_summary(counts: Counts, info: Dict[str, WordRow],
                    neighbours: Mapping[str, List[Tuple[str, str]]], min_count: int
                    ) -> Dict[str, Any]:
    """How much of one source's unknown text has a known respelling, per rule and in total."""
    examined = {w: n for w, n in counts.words.items() if n >= min_count and not info[w].known}

    def size(words: Iterable[str]) -> Dict[str, int]:
        chosen = list(words)
        return {"types": len(chosen), "tokens": sum(examined[w] for w in chosen)}

    return {
        "min_count": min_count,
        "examined": size(examined),
        "any": size(w for w in examined if neighbours[w]),
        "rules": {rule: size(w for w in examined if any(r == rule for r, _ in neighbours[w]))
                  for rule in VARIANT_RULES},
    }


def build_report(sources: Sequence[Source], akds: Sequence[str], describe: Describer,
                 variants_min_count: int = 0
                 ) -> Tuple[Dict[str, Any], Dict[str, Counts], List[Dict[str, WordRow]]]:
    """Count every source once, ask the app's code once per lexicon build, then summarise."""
    counted = {s.name: count_source(s) for s in sources}
    vocabulary = sorted(set().union(*(c.words.keys() for c in counted.values()))) if counted else []
    infos = [describe(vocabulary, akd) for akd in akds]
    for akd, info in zip(akds, infos):
        missing = [w for w in vocabulary if w not in info]
        if missing:
            raise ValueError(f"{akd}: no answer for {len(missing)} words, first {missing[0]!r}")
    respellings = [known_neighbours(counted, akd, info, describe, variants_min_count)
                   for akd, info in zip(akds, infos)] if variants_min_count > 0 else []
    report: Dict[str, Any] = {
        "schema": SCHEMA,
        "lexicons": [{"path": akd, "sha256": _sha256(akd)} for akd in akds],
        "sources": {},
    }
    for source in sources:
        counts = counted[source.name]
        hits = [units_with_unknown(source, info) for info in infos]
        entry: Dict[str, Any] = {
            "path": source.path,
            "kind": source.kind,
            "diagnostic": source.diagnostic,
            "lexicons": [summarise(counts, info, hit) for info, hit in zip(infos, hits)],
        }
        if len(infos) == 2:
            entry["comparison"] = compare(counts, infos[0], infos[1])
        for figures, info, neighbours in zip(entry["lexicons"], infos, respellings):
            figures["variants"] = variant_summary(counts, info, neighbours, variants_min_count)
            figures["variants"]["words"] = [
                (w, n, rule, v) for w, n in ranked_unknown(counts, info) if n >= variants_min_count
                for rule, v in neighbours[w]]
        report["sources"][source.name] = entry
    return report, counted, infos


def _sha256(path: str) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


# Output ----------------------------------------------------------------------------------------

def _percent(value: Optional[float]) -> str:
    return "n/a" if value is None else f"{100 * value:.2f}%"


def markdown_report(report: Dict[str, Any]) -> str:
    lines = ["# Vocabulary coverage", ""]
    for index, lexicon in enumerate(report["lexicons"]):
        lines.append(f"Lexicon {index + 1}: `{lexicon['path']}` (sha256 `{lexicon['sha256'][:16]}`)")
    for index in range(len(report["lexicons"])):
        lines += ["", f"## Lexicon {index + 1}", "",
                  "| Source | Units | Word tokens | Types | Definition | Token cov. | Type cov. "
                  "| Unknown rate | Units with unknown | Unique units with unknown |",
                  "| --- | ---: | ---: | ---: | --- | ---: | ---: | ---: | ---: | ---: |"]
        for name, source in report["sources"].items():
            figures = source["lexicons"][index]
            label = f"{name} (diagnostic)" if source["diagnostic"] else name
            for definition in DEFINITIONS:
                row = figures[definition]
                lines.append(
                    f"| {label} | {figures['units']} | {figures['word_tokens']} | "
                    f"{figures['word_types']} | {definition} | {_percent(row['token_coverage'])} | "
                    f"{_percent(row['type_coverage'])} | {_percent(row['unknown_word_rate'])} | "
                    f"{_percent(row['units_with_unknown'])} | "
                    f"{_percent(row['unique_units_with_unknown'])} |")
        lines += ["", "Known how (decoder definition), tokens / types:", "",
                  "| Source | " + " | ".join(HOW) + " | numbers | Latin |",
                  "| --- |" + " ---: |" * (len(HOW) + 2)]
        for name, source in report["sources"].items():
            figures = source["lexicons"][index]
            cells = [f"{figures['how'][h]['tokens']} / {figures['how'][h]['types']}" for h in HOW]
            lines.append(f"| {name} | " + " | ".join(cells)
                         + f" | {figures['number_tokens']} | {figures['latin_tokens']} |")
    for index in range(len(report["lexicons"])):
        checked = [(n, s["lexicons"][index]["variants"]) for n, s in report["sources"].items()
                   if "variants" in s["lexicons"][index]]
        if not checked:
            continue
        lines += ["", f"## Unknown words with a known respelling (lexicon {index + 1})", "",
                  f"Unknown words seen at least {checked[0][1]['min_count']} times. Cells are "
                  "types / tokens; a word can match several rules.", "",
                  "| Source | examined | any rule | " + " | ".join(VARIANT_RULES) + " |",
                  "| --- |" + " ---: |" * (len(VARIANT_RULES) + 2)]
        for name, variants in checked:
            cells = [variants["examined"], variants["any"]]
            cells += [variants["rules"][rule] for rule in VARIANT_RULES]
            lines.append(f"| {name} | "
                         + " | ".join(f"{c['types']} / {c['tokens']}" for c in cells) + " |")
    if len(report["lexicons"]) == 2:
        lines += ["", "## Lexicon 2 against lexicon 1", "",
                  "| Source | Newly known types / tokens | Newly unknown types / tokens |",
                  "| --- | ---: | ---: |"]
        for name, source in report["sources"].items():
            change = source["comparison"]
            cells = [f"{len(change[k])} / {sum(n for _, n in change[k])}"
                     for k in ("newly_known", "newly_unknown")]
            lines.append(f"| {name} | {cells[0]} | {cells[1]} |")
    return "\n".join(lines) + "\n"


_WORD_COLUMNS = ("word", "count", "units", "known", "how", "flags", "frequency", "tier", "root",
                 "suffix", "typing_known", "ranked")
_DIAGNOSTIC_NOTE = ("# DIAGNOSTIC ONLY: words of benchmark references. Never import them into a "
                    "dictionary, a language model or a rule.\n")


def write_words(path: Path, counts: Counts, info: Dict[str, WordRow], diagnostic: bool,
                unknown_only: bool) -> None:
    ordered = sorted(counts.words.items(), key=lambda item: (-item[1], item[0]))
    with path.open("w", encoding="utf-8", newline="\n") as out:
        if diagnostic:
            out.write(_DIAGNOSTIC_NOTE)
        out.write("\t".join(_WORD_COLUMNS) + "\n")
        for word, count in ordered:
            row = info[word]
            if unknown_only and row.known:
                continue
            out.write("\t".join((word, str(count), str(counts.unit_frequency[word]),
                                 str(int(row.known)), row.how, row.flags, str(row.frequency),
                                 row.tier, row.root, row.suffix, str(int(row.typing_known)),
                                 str(int(row.ranked)))) + "\n")


def write_variants(out_dir: Path, report: Dict[str, Any]) -> None:
    """Move the word lists of the variant check out of the report into one TSV per source."""
    for name, source in report["sources"].items():
        for index, figures in enumerate(source["lexicons"]):
            listed = figures.get("variants", {}).pop("words", None)
            if listed is None:
                continue
            suffix = "" if index == 0 else f".lexicon{index + 1}"
            with (out_dir / f"variants_{name}{suffix}.tsv").open("w", encoding="utf-8",
                                                                  newline="\n") as out:
                if source["diagnostic"]:
                    out.write(_DIAGNOSTIC_NOTE)
                out.write("word\tcount\trule\tknown_variant\n")
                for word, count, rule, variant in listed:
                    out.write(f"{word}\t{count}\t{rule}\t{variant}\n")


def write_outputs(out_dir: Path, report: Dict[str, Any], counted: Dict[str, Counts],
                  infos: Sequence[Dict[str, WordRow]]) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    write_variants(out_dir, report)
    (out_dir / "coverage.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=1, sort_keys=True) + "\n", encoding="utf-8")
    (out_dir / "coverage.md").write_text(markdown_report(report), encoding="utf-8")
    for name, counts in counted.items():
        diagnostic = report["sources"][name]["diagnostic"]
        for index, info in enumerate(infos):
            suffix = "" if index == 0 else f".lexicon{index + 1}"
            write_words(out_dir / f"words_{name}{suffix}.tsv", counts, info, diagnostic, False)
            write_words(out_dir / f"unknown_{name}{suffix}.tsv", counts, info, diagnostic, True)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--source", action="append", required=True, help="name=kind:path")
    parser.add_argument("--diagnostic", action="append", default=[], metavar="NAME",
                        help="source holding benchmark references: report only")
    parser.add_argument("--akd", default=DEFAULT_AKD, help="lexicon to measure")
    parser.add_argument("--compare-akd", help="a second lexicon build to compare with")
    parser.add_argument("--classpath", default=os.environ.get("AKSHAR_CLI_CLASSPATH"),
                        help="compiled core module and its jars (or AKSHAR_CLI_CLASSPATH)")
    parser.add_argument("--java", default="java")
    parser.add_argument("--heap", default="-Xmx1g")
    parser.add_argument("--variants", action="store_true",
                        help="also look for known respellings of unknown words")
    parser.add_argument("--variants-min-count", type=int, default=5, metavar="N",
                        help="with --variants, look at unknown words seen at least N times")
    parser.add_argument("--out-dir", required=True)
    args = parser.parse_args(argv)
    if not args.classpath:
        parser.error("--classpath or AKSHAR_CLI_CLASSPATH is required")
    sources = [parse_source(spec, args.diagnostic) for spec in args.source]
    names = [s.name for s in sources]
    if len(set(names)) != len(names):
        parser.error("source names must be unique")
    unmatched = set(args.diagnostic) - set(names)
    if unmatched:
        parser.error(f"--diagnostic names no source: {', '.join(sorted(unmatched))}")
    akds = [args.akd] + ([args.compare_akd] if args.compare_akd else [])
    if args.variants and args.variants_min_count < 1:
        parser.error("--variants-min-count must be at least 1")
    report, counted, infos = build_report(sources, akds,
                                          jvm_describer(args.classpath, args.java, args.heap),
                                          args.variants_min_count if args.variants else 0)
    write_outputs(Path(args.out_dir), report, counted, infos)
    sys.stdout.write(markdown_report(report))
    return 0


if __name__ == "__main__":
    sys.exit(main())
