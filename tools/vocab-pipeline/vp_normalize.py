#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stages 2 and 3: normalization and the mechanical filter.

Normalization makes two spellings of the same code-point sequence equal and nothing more. It
reuses the project functions (``akd_compiler.normalize_devanagari``, the look-alike and mark
repairs of ``audit_lexicon``) and counts what each rule changed. ZWJ and ZWNJ are kept after a
halanta, where Nepali orthography uses them (the eyelash र of गर्‍यो, the visible halanta of
भविष्यत्‌को); a joiner anywhere else changes nothing on screen and is removed.

The mechanical filter rejects tokens that cannot be a Nepali word by construction and names the
reason. It knows nothing about vocabulary: a token of another language written in well-formed
Devanagari passes. Rejected tokens are written out, never dropped.
"""

from __future__ import annotations

import re
import sys
import unicodedata
from pathlib import Path
from typing import Dict, List, Optional, Tuple

import vp_common as vc
import vp_registry as vr

_DICT_PIPELINE = Path(__file__).resolve().parents[1] / "dict-pipeline"
if str(_DICT_PIPELINE) not in sys.path:
    sys.path.insert(0, str(_DICT_PIPELINE))

import akd_compiler  # noqa: E402
import audit_lexicon  # noqa: E402

NORMALIZE_VERSION = "3"
MAX_CODE_POINTS = 30

VIRAMA = "\u094d"
ZWJ = "\u200d"
ZWNJ = "\u200c"
JOINERS = (ZWJ, ZWNJ)

NORMALIZATION_RULES = ("nfc", "project", "lookalike", "doubled-mark", "joiner-cosmetic", "joiner-edge")

# Code points for which the project normalization or the mark repair can change anything: a nukta
# or a precomposed nukta letter, or two combining marks in a row.
_MARK = "\u0900-\u0903\u093a-\u093c\u093e-\u094c\u094e\u094f\u0951-\u0957\u0962\u0963"
_NEEDS_PROJECT = re.compile(f"[\u093c\u0929\u0931\u0934\u0958-\u095f]|[{_MARK}][{_MARK}]")
_NEEDS_LOOKALIKE = re.compile("[\u0905\u090f\u0906\u093e][\u093e\u0947\u0948\u094b\u094c]")
_COSMETIC_JOINER = re.compile(f"(?<!{VIRAMA})[{ZWJ}{ZWNJ}]+|(?<={VIRAMA})([{ZWJ}{ZWNJ}])[{ZWJ}{ZWNJ}]+")
_EDGE_JOINER = re.compile(f"^[{ZWJ}{ZWNJ}]+|[{ZWJ}{ZWNJ}]+$")


def normalize(raw: str) -> Tuple[str, Tuple[str, ...]]:
    """The normalized token and the names of the rules that changed it, in the order applied."""
    changed: List[str] = []
    word = raw
    if not word.isascii():
        nfc = unicodedata.normalize("NFC", word)
        if nfc != word:
            changed.append("nfc")
            word = nfc
    if _NEEDS_PROJECT.search(word):
        projected = akd_compiler.normalize_devanagari(word)
        if projected != word:
            changed.append("project")
            word = projected
    if _NEEDS_LOOKALIKE.search(word):
        repaired = audit_lexicon.repair_lookalikes(word)
        if repaired != word:
            changed.append("lookalike")
            word = repaired
    if _NEEDS_PROJECT.search(word):
        ordered = audit_lexicon.reorder_marks(word)
        if ordered != word:
            changed.append("doubled-mark")
            word = ordered
    if ZWJ in word or ZWNJ in word:
        kept = _COSMETIC_JOINER.sub(lambda m: m.group(1) or "", word)
        if kept != word:
            changed.append("joiner-cosmetic")
            word = kept
        trimmed = _EDGE_JOINER.sub("", word)
        if trimmed != word:
            changed.append("joiner-edge")
            word = trimmed
    return word, tuple(changed)


# ---------------------------------------------------------------------------------------------
# Mechanical filter
# ---------------------------------------------------------------------------------------------

_CONS = "[\u0915-\u0939\u0958-\u095f]\u093c?"
_JOIN = f"{VIRAMA}[{ZWJ}{ZWNJ}]?"
_CLUSTER = f"{_CONS}(?:{_JOIN}{_CONS})*"
_TAIL = "[\u093e-\u094c\u0962\u0963]?[\u0901\u0902]?\u0903?"
_VOWEL = "[\u0905-\u0914\u0960\u0961][\u0901\u0902]?\u0903?"
_UNIT = f"(?:{_CLUSTER}{_TAIL}|{_VOWEL}|\u0950|\u093d)"
# A sequence of well-formed orthographic syllables, optionally ending in a consonant with halanta.
WELL_FORMED = re.compile(f"^{_UNIT}*(?:{_UNIT}|{_CLUSTER}{VIRAMA})$")

# Letters and signs of the Devanagari block that Nepali spelling does not use: the short e and o
# of Dravidian transliteration, letters made for Sindhi, Kashmiri and Marwari, Vedic accents, the
# inverted candrabindu, the abbreviation sign and the danda.
OUTSIDE_NEPALI = re.compile(
    "[\u0900\u0904\u090e\u0912\u0929\u0931\u0934\u093a\u093b\u0946\u094a\u094e\u094f\u0951-\u0957"
    "\u0964\u0965\u0970-\u097f\ua8e0-\ua8ff]"
)
_DEVANAGARI = re.compile("[\u0900-\u097f\ua8e0-\ua8ff]")
_NOT_DEVANAGARI = re.compile(f"[^\u0900-\u097f\ua8e0-\ua8ff{ZWJ}{ZWNJ}]")
_DIGIT = re.compile("[0-9\u0966-\u096f]")
_URL_OR_MARKUP = re.compile(r"https?|www\.|://|\.(?:com|org|net|np)\b|&[a-z]+;|[<>]|=\"|href|\.(?:html?|php|jpg|png)\b", re.I)
_SAME_THREE = re.compile(r"(.)\1\1")
_UNIT_FOUR = re.compile(r"^(.{1,4}?)\1{3,}$")
_LETTER = re.compile("[\u0905-\u0939\u0950\u0958-\u0961]")
_LONE_HALANTA = re.compile(f"^{_CONS}{VIRAMA}$")

_AUDIT_REASON = {
    "leading_combining_mark": "dependent-sign-initial",
    "lone_consonant_with_virama": "lone-consonant-halanta",
    "digit": "digit-inside",
    "punctuation": "punctuation",
    "non_devanagari": "mixed-script",
    "no_devanagari_letter": "no-letter",
    "empty": "empty",
}

REASONS = (
    "empty", "url-or-markup", "non-devanagari", "mixed-script", "digit-inside", "punctuation", "letter-outside-nepali",
    "no-letter", "dependent-sign-initial", "impossible-sequence", "lone-consonant-halanta", "repeated-run", "too-long",
)


def mechanical_reasons(word: str, raw: Optional[str] = None) -> Tuple[str, ...]:
    """Reason codes for rejecting ``word`` (already normalized); empty when it passes.

    ``impossible-sequence`` carries the sequence found after a colon. The order of the result is
    the order of ``REASONS``, so the first code is the one reports count.
    """
    found: List[str] = []
    if not word:
        return ("empty",)
    if raw is not None and _URL_OR_MARKUP.search(raw):
        found.append("url-or-markup")
    other = _NOT_DEVANAGARI.findall(word)
    if not _DEVANAGARI.search(word):
        found.append("non-devanagari")
    elif other:
        if any(c.isalpha() for c in other):
            found.append("mixed-script")
        elif not all(c.isdigit() for c in other):
            found.append("punctuation")
    if _DIGIT.search(word):
        found.append("digit-inside")
    if OUTSIDE_NEPALI.search(word):
        code = "punctuation" if re.search("[\u0964\u0965\u0970]", word) else "letter-outside-nepali"
        if code not in found:
            found.append(code)
    if len(word) > MAX_CODE_POINTS:
        found.append("too-long")
    if _SAME_THREE.search(word) or _UNIT_FOUR.match(word):
        found.append("repeated-run")
    if not WELL_FORMED.match(word):
        if _LONE_HALANTA.match(word):
            found.append("lone-consonant-halanta")
        for reason in audit_lexicon.malformed_reasons(word):
            mapped = _AUDIT_REASON.get(reason, "impossible-sequence:" + reason.replace("_", "-"))
            if mapped == "mixed-script" and "non-devanagari" in found:
                continue
            if mapped not in found:
                found.append(mapped)
    elif _LONE_HALANTA.match(word):
        found.append("lone-consonant-halanta")
    if not _LETTER.search(word) and "no-letter" not in found and "non-devanagari" not in found:
        found.append("no-letter")
    order = {r: i for i, r in enumerate(REASONS)}
    return tuple(sorted(found, key=lambda r: (order.get(r.split(":", 1)[0], len(order)), r)))


# ---------------------------------------------------------------------------------------------
# One source
# ---------------------------------------------------------------------------------------------


def _int(text: str) -> int:
    try:
        return int(text)
    except ValueError:
        return 0


def normalize_source(types_path: Path, out_dir: Path, tmp: Path) -> Dict[str, object]:
    """Writes ``ok.tsv`` (word, count, docs; sorted, one row per word), ``rejected.tsv`` (raw,
    normalized, reasons, count, docs) and ``changed.tsv`` (raw, normalized, rules)."""
    out_dir.mkdir(parents=True, exist_ok=True)
    rule_counts = {r: 0 for r in NORMALIZATION_RULES}
    reason_counts: Dict[str, int] = {}
    rows_in = rows_changed = rows_rejected = 0
    sink = vc.SortSink(tmp, memory="300M")
    with vc.Writer(out_dir / "rejected.tsv") as rejected, vc.Writer(out_dir / "changed.tsv") as changed:
        for cols in vc.rows(types_path):
            if not cols or not cols[0]:
                continue
            rows_in += 1
            raw = cols[0]
            count = _int(cols[1]) if len(cols) > 1 else 0
            docs = _int(cols[2]) if len(cols) > 2 else 0
            word, rules = normalize(raw)
            if rules:
                rows_changed += 1
                for r in rules:
                    rule_counts[r] += 1
            reasons = mechanical_reasons(word, raw)
            if reasons:
                rows_rejected += 1
                first = reasons[0].split(":", 1)[0]
                reason_counts[first] = reason_counts.get(first, 0) + 1
                rejected.row((raw, word, ",".join(reasons), count, docs))
                continue
            if rules:
                changed.row((raw, word, ",".join(rules)))
            sink.row((word, count, docs))
        ok_rows = merged = 0
        with vc.Writer(out_dir / "ok.tsv") as ok:
            for word, bucket in vc.groups(sink.sorted_rows()):
                if len(bucket) > 1:
                    merged += len(bucket) - 1
                ok.row((word, sum(int(b[1]) for b in bucket), sum(int(b[2]) for b in bucket)))
                ok_rows += 1
    stats: Dict[str, object] = {
        "rows_in": rows_in, "rows_changed_by_normalization": rows_changed, "changed_by_rule": rule_counts,
        "rows_rejected": rows_rejected, "rejected_by_first_reason": dict(sorted(reason_counts.items())),
        "rows_merged_after_normalization": merged, "words_out": ok_rows,
    }
    vc.write_json(out_dir / "stats.json", stats)
    return stats


def cache_dir(run: vc.Run, source: vr.Source) -> Path:
    here = Path(__file__).resolve()
    code = vc.stable_hash(here.read_text(encoding="utf-8") + NORMALIZE_VERSION) % (16 ** 8)
    return run.cache / "norm" / f"{source.id}.{source.sha256[:16]}.{code:08x}"


def run_stage(run: vc.Run, force: bool = False) -> Dict[str, object]:
    """Normalizes every used source of the registry; a source that is cached is not read again."""
    import json

    sources = vr.used(vr.read(run.work / "registry.tsv"))
    per_source: Dict[str, object] = {}
    total_rules = {r: 0 for r in NORMALIZATION_RULES}
    total_reasons: Dict[str, int] = {}
    totals = {"rows_in": 0, "rows_changed_by_normalization": 0, "rows_rejected": 0, "words_out": 0,
              "rows_merged_after_normalization": 0}
    reused = 0
    with vc.Writer(run.work / "norm-dirs.tsv") as index:
        for s in sources:
            types_path = run.sources / s.id / "types.tsv.gz"
            if vc.sha256_file(types_path) != s.sha256:
                raise SystemExit(f"{s.id}: types.tsv.gz changed after the registry was written; run 'registry' again")
            folder = cache_dir(run, s)
            stats_path = folder / "stats.json"
            if stats_path.exists() and not force:
                stats = json.loads(stats_path.read_text(encoding="utf-8"))
                reused += 1
            else:
                vc.log(f"normalize {s.id}")
                stats = normalize_source(types_path, folder, run.tmp)
            per_source[s.id] = stats
            index.row((s.index, s.id, folder))
            for k in totals:
                totals[k] += int(stats[k])  # type: ignore[call-overload]
            for k, v in stats["changed_by_rule"].items():  # type: ignore[union-attr]
                total_rules[k] += v
            for k, v in stats["rejected_by_first_reason"].items():  # type: ignore[union-attr]
                total_reasons[k] = total_reasons.get(k, 0) + v
    result: Dict[str, object] = dict(totals)
    result.update({
        "sources": len(sources), "sources_reused_from_cache": reused, "changed_by_rule": total_rules,
        "rejected_rows_by_first_reason": dict(sorted(total_reasons.items())), "per_source": per_source,
        "max_code_points": MAX_CODE_POINTS, "normalize_version": NORMALIZE_VERSION,
    })
    run.write_stats("normalize", result)
    return result


def norm_dirs(run: vc.Run) -> List[Tuple[int, str, Path]]:
    return [(int(r[0]), r[1], Path(r[2])) for r in vc.rows(run.work / "norm-dirs.tsv")]
