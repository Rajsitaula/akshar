#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
# http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Deterministic workload generator for the Akshar Kotlin linguistic engine benchmark.

Generates recorded sequences of realistic key events with context across all
linguistic operations used by Akshar's IME providers:
  - romanized_typing (keystroke-by-keystroke in sentence/paragraph context)
  - mixed_english (code-switching, URLs/emails/handles, pure English typing)
  - capitals (Title Case, ALL CAPS, mixed-case brand names, camelCase/snake_case)
  - devanagari_compose (conjuncts, eyelash-ra, ZWNJ, Preeti ikar reorder)
  - devanagari_suggest (Bakaman/Devanagari prefix completions + conservative checks)
  - spelling_faults (Devanagari typos, FAR-protected valid words, English typos)
  - backspace_retype (backspace deletion + mid-word retyping + correction undo)
  - cursor_in_word (non-empty text_after, akshara boundaries, mid-word edits)
  - personal_words (overlay add/shortcut/block/learn/reject + private session guard)
  - next_word (bigram/trigram Nepali & English post-space prediction with AKLM)
  - glide_path (2D QWERTY polylines with jitter/overshoot in Romanized & English)
  - smart_phrase (200- and 2,000-phrase indexes, matches, misses, search)
  - unseen_words (OOV Nepali/Devanagari words verified absent from akshar_ne_v1.tsv)
  - auto_commit (synchronous Space/Enter commit resolution)

Warm-up, smoke, full, and held-out sets are generated separately with enforced
disjointness. Pure Python 3 standard library; seeded and byte-reproducible.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import pathlib
import random
import sys
import unicodedata
from collections import Counter
from typing import Any, Dict, List, Optional, Sequence, Set, Tuple

GENERATOR_VERSION = "1.0.0"
DEFAULT_SEED = 20261231
SCHEMA_VERSION = "akshar-rust-bench-workload-v1"

KEYBOARD_WIDTH = 1080.0
ROW_HEIGHT = 140.0
KEY_MARGIN_H = 8.0
KEY_MARGIN_V = 10.0

SOURCES_AND_LICENCES = [
    {
        "name": "Akshar Seed Benchmark Dataset (0.1.0-seed)",
        "path": "benchmarks/datasets/*.jsonl",
        "license": "CC0-1.0",
        "usage": "measured_smoke, measured_full (never warmup)",
    },
    {
        "name": "Akshar Expanded Real-World Dataset (0.2.0-expanded)",
        "path": "benchmarks/datasets/v2_realworld/*.jsonl",
        "license": "CC0-1.0",
        "usage": "measured_smoke, measured_full (never warmup)",
    },
    {
        "name": "Akshar Independent Held-Out Dataset (0.3.0-heldout)",
        "path": "benchmarks/datasets/v3_heldout/*.jsonl",
        "license": "CC0-1.0",
        "usage": "heldout_final only (never warmup, smoke, or measured_full)",
    },
    {
        "name": "Akshar Core Golden Test Vectors (v1)",
        "path": "core/nepali-linguistics/testvectors/v1/*.jsonl",
        "license": "Apache-2.0",
        "usage": "warmup only (disjoint from measured and heldout)",
    },
    {
        "name": "Akshar Romanized QWERTY Layout Geometry",
        "path": "app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_romanized.json",
        "license": "Apache-2.0",
        "usage": "key center coordinates for synthetic 2D glide polylines",
    },
    {
        "name": "Akshar Mixed-Case Names List (akshar_names_v1.txt)",
        "path": "app/src/main/assets/ime/dict/names/akshar_names_v1.txt",
        "license": "CC0-1.0 AND Apache-2.0",
        "usage": "mixed-case brand/entity tokens for capitals workload",
    },
    {
        "name": "Akshar Bundled Nepali Lexicon (akshar_ne_v1.tsv)",
        "path": "app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv",
        "license": "LGPL-2.1-only AND CC-BY-4.0 AND CC-BY-3.0 AND LicenseRef-CC-BY-2.0-FR AND CC0-1.0 AND Apache-2.0 AND MIT",
        "usage": "OOV verification for unseen_words and disjoint warmup word sampling",
    },
    {
        "name": "Seeded Synthetic Sequences (generate_workloads.py)",
        "path": "benchmarks/rust-core/generate_workloads.py",
        "license": "Apache-2.0",
        "usage": "capitals, backspace_retype, cursor_in_word, personal_words, glide_path, smart_phrase, unseen_words",
    },
]


def nfc(text: str) -> str:
    return unicodedata.normalize("NFC", text)


def read_jsonl(path: pathlib.Path) -> List[Dict[str, Any]]:
    records: List[Dict[str, Any]] = []
    with path.open("r", encoding="utf-8") as fh:
        for line in fh:
            s = line.strip()
            if s:
                records.append(json.loads(s))
    return records


def sha256_file(path: pathlib.Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def load_qwerty_centers(repo_root: pathlib.Path) -> Dict[str, Tuple[float, float, float, float]]:
    """Compute QWERTY key centers matching RomanizedNepaliGlideRegressionTest."""
    layout_path = (
        repo_root
        / "app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_romanized.json"
    )
    rows = json.loads(layout_path.read_text(encoding="utf-8"))
    centers: Dict[str, Tuple[float, float, float, float]] = {}
    # Match TextKeyboard row geometry: 10 columns nominal; row 1 inset 0.5 key, row 2 inset 1.5 keys.
    row_offsets = [0.0, 0.5, 1.5]
    unit_w = KEYBOARD_WIDTH / 10.0
    for row_idx, row in enumerate(rows[:3]):
        y_center = (row_idx + 1) * ROW_HEIGHT + ROW_HEIGHT / 2.0  # row 0 reserved for digit row
        offset = row_offsets[row_idx] if row_idx < len(row_offsets) else 0.0
        for col_idx, key_obj in enumerate(row):
            lower = key_obj.get("lower", {})
            code = lower.get("code")
            if isinstance(code, int) and ord("a") <= code <= ord("z"):
                cx = (offset + col_idx + 0.5) * unit_w
                w = unit_w - KEY_MARGIN_H
                h = ROW_HEIGHT - KEY_MARGIN_V
                centers[chr(code)] = (cx, y_center, w, h)
    return centers


def synthesize_glide_polyline(
    word: str,
    centers: Dict[str, Tuple[float, float, float, float]],
    rng: random.Random,
    jitter_ratio: float = 0.14,
) -> List[List[float]]:
    """Generate a realistic 2D touch polyline with smooth arc interpolation and finger jitter."""
    letters = [ch for ch in word.lower() if ch in centers]
    if len(letters) < 2:
        return []
    anchors: List[Tuple[float, float]] = []
    for idx, ch in enumerate(letters):
        cx, cy, w, h = centers[ch]
        if idx > 0 and letters[idx - 1] == ch:
            # Small loop around double letters, matching human swipe motion.
            anchors.append((cx + w * 0.22, cy - h * 0.18))
            anchors.append((cx - w * 0.20, cy + h * 0.18))
        else:
            jx = rng.gauss(0.0, w * jitter_ratio)
            jy = rng.gauss(0.0, h * jitter_ratio)
            # Keep endpoints tighter than interior turns.
            if idx == 0 or idx == len(letters) - 1:
                jx *= 0.6
                jy *= 0.6
            anchors.append((cx + jx, cy + jy))

    points: List[List[float]] = []
    for i in range(len(anchors) - 1):
        x0, y0 = anchors[i]
        x1, y1 = anchors[i + 1]
        dist = math.hypot(x1 - x0, y1 - y0)
        steps = max(3, min(12, int(dist / 26.0) + 2))
        # Slight mid-segment bow to mimic natural finger arc.
        bow = rng.gauss(0.0, min(12.0, dist * 0.04))
        nx = -(y1 - y0) / (dist + 1e-6)
        ny = (x1 - x0) / (dist + 1e-6)
        for s in range(steps):
            t = s / float(steps)
            arc = math.sin(math.pi * t) * bow
            px = x0 + (x1 - x0) * t + nx * arc + rng.gauss(0.0, 1.5)
            py = y0 + (y1 - y0) * t + ny * arc + rng.gauss(0.0, 1.5)
            points.append([round(px, 2), round(py, 2)])
    lx, ly = anchors[-1]
    points.append([round(lx, 2), round(ly, 2)])
    return points


def load_dictionary_words(repo_root: pathlib.Path) -> Set[str]:
    tsv_path = repo_root / "app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv"
    words: Set[str] = set()
    with tsv_path.open("r", encoding="utf-8") as fh:
        for line in fh:
            s = line.strip()
            if not s or s.startswith("#"):
                continue
            w = s.split("\t", 1)[0].strip()
            if w:
                words.add(nfc(w))
    return words


def load_mixed_case_names(repo_root: pathlib.Path) -> List[str]:
    names_path = repo_root / "app/src/main/assets/ime/dict/names/akshar_names_v1.txt"
    names: List[str] = []
    with names_path.open("r", encoding="utf-8") as fh:
        for line in fh:
            s = line.strip()
            if not s or s.startswith("#"):
                continue
            if 4 <= len(s) <= 14 and s.isalpha() and any(c.isupper() for c in s[1:]) and any(c.islower() for c in s):
                names.append(s)
    return names


class EventStreamBuilder:
    """Builds a sequence of workload events with sequential IDs and clean session boundaries."""

    def __init__(self, prefix: str) -> None:
        self.prefix = prefix
        self.events: List[Dict[str, Any]] = []
        self._seq = 0

    def next_id(self) -> str:
        self._seq += 1
        return f"{self.prefix}-{self._seq:06d}"

    def emit(
        self,
        *,
        session_id: str,
        op: str,
        op_class: str,
        text_before: str = "",
        text_after: str = "",
        composing: str = "",
        prev_word: Optional[str] = None,
        prev_prev_word: Optional[str] = None,
        max_candidates: int = 8,
        is_private_session: bool = False,
        can_use_personal_data: bool = True,
        timed: bool = True,
        extra: Optional[Dict[str, Any]] = None,
        eval_info: Optional[Dict[str, Any]] = None,
    ) -> None:
        rec: Dict[str, Any] = {
            "id": self.next_id(),
            "session_id": session_id,
            "op": op,
            "op_class": op_class,
            "text_before": text_before,
            "text_after": text_after,
            "composing": composing,
            "prev_word": prev_word,
            "prev_prev_word": prev_prev_word,
            "max_candidates": max_candidates,
            "is_private_session": is_private_session,
            "can_use_personal_data": can_use_personal_data,
            "timed": timed,
        }
        if extra:
            rec.update(extra)
        if eval_info is not None:
            rec["eval"] = eval_info
        self.events.append(rec)

    def emit_session_reset(self, session_id: str) -> None:
        self.emit(
            session_id=session_id,
            op="session_reset",
            op_class="control",
            timed=False,
        )

    def emit_session_end(self, session_id: str) -> None:
        self.emit(
            session_id=session_id,
            op="session_end",
            op_class="control",
            timed=False,
        )


def is_devanagari(text: str) -> bool:
    return any("\u0900" <= ch <= "\u097F" for ch in text)


def split_token_punct(raw: str) -> Tuple[str, str, str]:
    start = 0
    while start < len(raw) and not (raw[start].isalnum() or raw[start] in "@#"):
        start += 1
    end = len(raw)
    while end > start and not raw[end - 1].isalnum():
        end -= 1
    return raw[:start], raw[start:end], raw[end:]


def emit_romanized_sentence(
    builder: EventStreamBuilder,
    session_id: str,
    rec: Dict[str, Any],
    default_class: str,
    include_next_word: bool = True,
    include_autocommit: bool = True,
) -> None:
    """Emit keystroke-by-keystroke events for a word-aligned Romanized sentence."""
    alignments = rec.get("word_alignments") or []
    src_id = rec.get("id", "unknown")
    cat = rec.get("category", "")
    is_mixed_cat = "mixed" in cat or "code_switch" in cat
    sentence_text = ""
    prev_word: Optional[str] = None
    prev_prev_word: Optional[str] = None

    if alignments:
        pairs = [
            (a["input"], a["expected"], a.get("script", "devanagari"))
            for a in alignments
        ]
    else:
        raw_toks = rec["input"].split()
        exp_toks = rec["expected"].split()
        pairs = [
            (r, exp_toks[i] if i < len(exp_toks) else r, "devanagari")
            for i, r in enumerate(raw_toks)
        ]

    for w_idx, (raw_tok, exp_tok, script) in enumerate(pairs):
        lead, core, trail = split_token_punct(raw_tok)
        token_to_type = core if core else raw_tok
        op_class = (
            "mixed_english"
            if (script == "latin" or is_mixed_cat and not is_devanagari(exp_tok))
            else default_class
        )
        prefix_before_word = sentence_text + lead
        for k in range(1, len(token_to_type) + 1):
            comp = token_to_type[:k]
            is_final = k == len(token_to_type)
            eval_info = None
            if is_final:
                track = "english_preserve" if script == "latin" else "romanized_sentence_word"
                eval_info = {
                    "track": track,
                    "expected": nfc(exp_tok),
                    "acceptable_alternatives": [],
                    "must_not_autocorrect": False,
                    "source_id": f"{src_id}#w{w_idx}",
                }
            builder.emit(
                session_id=session_id,
                op="romanized_suggest",
                op_class=op_class,
                text_before=prefix_before_word + comp,
                composing=comp,
                prev_word=prev_word,
                prev_prev_word=prev_prev_word,
                max_candidates=8,
                eval_info=eval_info,
            )
        if include_autocommit and token_to_type:
            builder.emit(
                session_id=session_id,
                op="romanized_autocommit",
                op_class="auto_commit",
                text_before=prefix_before_word + token_to_type,
                composing=token_to_type,
                prev_word=prev_word,
                prev_prev_word=prev_prev_word,
                max_candidates=4,
            )
        # Advance editor state with the reference committed token (simulating user accepting).
        committed = nfc(exp_tok)
        sentence_text = prefix_before_word + committed + trail + " "
        if is_devanagari(committed):
            prev_prev_word = prev_word
            prev_word = committed
        elif committed.isdigit() or committed.isalpha():
            prev_prev_word = None
            prev_word = committed
        else:
            prev_prev_word = None
            prev_word = None

        if include_next_word and prev_word and is_devanagari(prev_word) and w_idx < len(pairs) - 1:
            next_exp = nfc(pairs[w_idx + 1][1])
            nw_eval = None
            if is_devanagari(next_exp):
                nw_eval = {
                    "track": "next_word_sentence",
                    "expected": next_exp,
                    "acceptable_alternatives": [],
                    "must_not_autocorrect": False,
                    "source_id": f"{src_id}#nw{w_idx}",
                }
            builder.emit(
                session_id=session_id,
                op="next_word",
                op_class="next_word",
                text_before=sentence_text,
                composing="",
                prev_word=prev_word,
                prev_prev_word=prev_prev_word,
                max_candidates=8,
                eval_info=nw_eval,
            )


def emit_contextualized_word_session(
    builder: EventStreamBuilder,
    session_id: str,
    word_records: Sequence[Dict[str, Any]],
    include_autocommit: bool = True,
) -> None:
    """Emit keystroke-by-keystroke word typing in a multi-sentence note session.

    Words follow a sentence boundary (danda + space) inside a continuous editor
    buffer so text_before carries realistic multi-sentence history while keeping
    per-word ground truth uncorrupted by random preceding words.
    """
    buffer_text = "नमस्ते । "
    for idx, rec in enumerate(word_records):
        raw = rec["input"]
        expected = nfc(rec["expected"])
        alts = [nfc(a) for a in (rec.get("acceptable_alternatives") or [])]
        cat = rec.get("category", "")
        is_english = cat in ("english_preservation", "bypass_token") or rec.get("script_target") == "latin"
        op_class = "mixed_english" if is_english else "romanized_typing"
        for k in range(1, len(raw) + 1):
            comp = raw[:k]
            is_final = k == len(raw)
            eval_info = None
            if is_final:
                eval_info = {
                    "track": "english_preserve" if is_english else "romanized_word",
                    "expected": expected,
                    "acceptable_alternatives": alts,
                    "must_not_autocorrect": False,
                    "source_id": rec.get("id", f"w-{idx}"),
                }
            builder.emit(
                session_id=session_id,
                op="romanized_suggest",
                op_class=op_class,
                text_before=buffer_text + comp,
                composing=comp,
                prev_word=None,
                prev_prev_word=None,
                max_candidates=8,
                eval_info=eval_info,
            )
        if include_autocommit and idx % 2 == 0:
            builder.emit(
                session_id=session_id,
                op="romanized_autocommit",
                op_class="auto_commit",
                text_before=buffer_text + raw,
                composing=raw,
                prev_word=None,
                prev_prev_word=None,
                max_candidates=4,
            )
        buffer_text += expected + " । "
        if len(buffer_text) > 400:
            buffer_text = buffer_text[-180:]


def emit_capitals_session(
    builder: EventStreamBuilder,
    session_id: str,
    mixed_names: Sequence[str],
    smoke: bool,
) -> None:
    """Emit Title Case, ALL CAPS, mixed-case brand names, and camelCase/snake_case cases."""
    cases: List[Tuple[str, str, str, Optional[str], str, List[str]]] = [
        # (frame_before, prev_word, input, expected, track, alts)
        ("आज ", "आज", "Namaste", "नमस्ते", "capitals", []),
        ("म ", "म", "Kathmandu", "काठमाडौँ", "capitals", ["काठमाडौं"]),
        ("हाम्रो ", "हाम्रो", "Nepal", "नेपाल", "capitals", []),
        ("यो ", "यो", "HAMRO", "हाम्रो", "capitals", []),
        ("मेरो ", "मेरो", "NEPAL", "नेपाल", "capitals", []),
        ("उनी ", "उनी", "Pokhara", "पोखरा", "capitals", []),
        ("आज ", "आज", "Tapai", "तपाईं", "capitals", ["तपाई"]),
        ("यो ", "यो", "Sanchai", "सञ्चै", "capitals", ["सन्चै"]),
        ("मैले ", "मैले", "eSewa", "eSewa", "capitals", []),
        ("मलाई ", "मलाई", "iPhone", "iPhone", "capitals", []),
        ("आज ", "आज", "GitHub", "GitHub", "capitals", []),
        ("यो ", "यो", "YouTube", "YouTube", "capitals", []),
        ("मेरो ", "मेरो", "WhatsApp", "WhatsApp", "capitals", []),
        ("आज ", "आज", "MacBook", "MacBook", "capitals", []),
        ("यो ", "यो", "JavaScript", "JavaScript", "capitals", []),
        ("कोडमा ", "कोडमा", "myUserId", "myUserId", "capitals", []),
        ("फाइल ", "फाइल", "api_key_v2", "api_key_v2", "capitals", []),
        ("वर्ग ", "वर्ग", "HttpRequest", "HttpRequest", "capitals", []),
    ]
    if not smoke:
        # Add sampled real mixed-case entries from akshar_names_v1.txt
        for name in mixed_names[:24]:
            cases.append(("यो ", "यो", name, name, "capitals", []))
        cases.extend([
            ("हामी ", "हामी", "DHANYABAD", "धन्यवाद", "capitals", []),
            ("तपाईं ", "तपाईं", "Bholi", "भोलि", "capitals", []),
            ("उहाँ ", "उहाँ", "Lalitpur", "ललितपुर", "capitals", []),
            ("यो ", "यो", "Bhaktapur", "भक्तपुर", "capitals", []),
            ("नेपालको ", "नेपालको", "Sagarmatha", "सगरमाथा", "capitals", []),
            ("आजको ", "आजको", "Meeting", "Meeting", "capitals", ["meeting"]),
            ("मेरो ", "मेरो", "Office", "Office", "capitals", ["office"]),
            ("कोड ", "कोड", "parseJsonLine", "parseJsonLine", "capitals", []),
        ])

    for idx, (frame, prev, raw, expected, track, alts) in enumerate(cases):
        for k in range(1, len(raw) + 1):
            comp = raw[:k]
            is_final = k == len(raw)
            eval_info = (
                {
                    "track": track,
                    "expected": nfc(expected),
                    "acceptable_alternatives": [nfc(a) for a in alts],
                    "must_not_autocorrect": False,
                    "source_id": f"cap-{idx:03d}",
                }
                if is_final
                else None
            )
            builder.emit(
                session_id=session_id,
                op="romanized_suggest",
                op_class="capitals",
                text_before=frame + comp,
                composing=comp,
                prev_word=prev,
                prev_prev_word=None,
                max_candidates=8,
                eval_info=eval_info,
            )


def emit_english_typing_session(
    builder: EventStreamBuilder,
    session_id: str,
    smoke: bool,
) -> None:
    """Emit realistic English typing sessions through LatinLanguageProvider -> EnglishWordEngine."""
    sentences = [
        "please send the meeting schedule tomorrow morning",
        "we should check the office wifi connection before class",
        "thank you for your quick update on the project report",
        "good morning everyone hope you have a great day",
    ]
    if not smoke:
        sentences.extend([
            "the flight ticket and hotel reservation are confirmed today",
            "can you review the software benchmark results this afternoon",
            "my laptop battery needs charging before the evening call",
            "let us discuss the budget and timeline at lunch",
        ])

    for s_idx, sent in enumerate(sentences):
        words = sent.split()
        buf = ""
        prev: Optional[str] = None
        for w_idx, word in enumerate(words):
            for k in range(1, len(word) + 1):
                comp = word[:k]
                builder.emit(
                    session_id=session_id,
                    op="english_suggest",
                    op_class="mixed_english",
                    text_before=buf + comp,
                    composing=comp,
                    prev_word=prev,
                    max_candidates=8,
                    extra={"autocorrect_enabled": True},
                )
            buf += word + " "
            prev = word
            if w_idx < len(words) - 1:
                builder.emit(
                    session_id=session_id,
                    op="english_suggest",
                    op_class="next_word",
                    text_before=buf,
                    composing="",
                    prev_word=prev,
                    max_candidates=8,
                    extra={"autocorrect_enabled": False},
                )


def emit_devanagari_typing_sessions(
    builder: EventStreamBuilder,
    session_id: str,
    unicode_cases: Sequence[Dict[str, Any]],
    deva_sentences: Sequence[List[str]],
) -> None:
    """Emit Devanagari Unicode composition and incremental Bakaman suggestion sequences."""
    # 1. Unicode composition cases (conjuncts, eyelash-ra, Preeti ikar reorder)
    for rec in unicode_cases:
        operation = rec["operation"]
        seq = rec["input_sequence"]
        if operation == "backspace_delete":
            continue  # Handled in backspace_retype
        preeti = operation == "preeti_ikar_reorder"
        buf = ""
        for step_idx, key in enumerate(seq):
            is_final = step_idx == len(seq) - 1
            eval_info = (
                {
                    "track": "unicode",
                    "expected": nfc(rec["expected"]),
                    "acceptable_alternatives": [],
                    "must_not_autocorrect": False,
                    "source_id": rec["id"],
                }
                if is_final
                else None
            )
            builder.emit(
                session_id=session_id,
                op="devanagari_compose",
                op_class="devanagari_compose",
                text_before=buf,
                composing=buf,
                extra={
                    "insert_text": key,
                    "preeti_ikar_reorder": preeti,
                    "preeti_full_mode": False,
                    "reset_buffer": step_idx == 0,
                },
                eval_info=eval_info,
            )
            # Runner maintains its own exact compose buffer per reset_buffer; store approximate trace.
            buf = buf + key

    # 2. Incremental Devanagari sentence typing: compose codepoint-by-codepoint + devanagari_suggest
    for s_idx, words in enumerate(deva_sentences):
        sent_buf = ""
        prev: Optional[str] = None
        prev_prev: Optional[str] = None
        for word in words:
            w = nfc(word)
            if not is_devanagari(w):
                sent_buf += w + " "
                prev_prev = None
                prev = None
                continue
            cur = ""
            for ch_idx, ch in enumerate(w):
                builder.emit(
                    session_id=session_id,
                    op="devanagari_compose",
                    op_class="devanagari_compose",
                    text_before=sent_buf + cur,
                    composing=cur,
                    prev_word=prev,
                    prev_prev_word=prev_prev,
                    extra={
                        "insert_text": ch,
                        "preeti_ikar_reorder": False,
                        "preeti_full_mode": False,
                        "reset_buffer": ch_idx == 0,
                    },
                )
                cur += ch
                builder.emit(
                    session_id=session_id,
                    op="devanagari_suggest",
                    op_class="devanagari_suggest",
                    text_before=sent_buf + cur,
                    composing=cur,
                    prev_word=prev,
                    prev_prev_word=prev_prev,
                    max_candidates=8,
                )
            sent_buf += w + " "
            prev_prev = prev
            prev = w


def emit_spelling_faults_session(
    builder: EventStreamBuilder,
    session_id: str,
    spelling_cases: Sequence[Dict[str, Any]],
    smoke: bool,
) -> None:
    """Emit Devanagari spelling faults + FAR-protected words + English typos."""
    frames = [
        ("आज ", "आज", None),
        ("मेरो ", "मेरो", None),
        ("हाम्रो देश ", "देश", "हाम्रो"),
        ("त्यो राम्रो ", "राम्रो", "त्यो"),
        ("मलाई यो ", "यो", "मलाई"),
    ]
    for idx, rec in enumerate(spelling_cases):
        frame, prev, prev_prev = frames[idx % len(frames)]
        inp = nfc(rec["input"])
        expected = nfc(rec["expected"])
        alts = [nfc(a) for a in (rec.get("acceptable_alternatives") or [])]
        protected = bool(rec.get("must_not_autocorrect", False))
        track = "spelling_protected" if protected else "spelling_typo"
        builder.emit(
            session_id=session_id,
            op="devanagari_autocorrect",
            op_class="spelling_faults",
            text_before=frame + inp,
            composing=inp,
            prev_word=prev,
            prev_prev_word=prev_prev,
            max_candidates=5,
            extra={"conservative_opt_in": True},
            eval_info={
                "track": track,
                "expected": expected,
                "acceptable_alternatives": alts,
                "must_not_autocorrect": protected,
                "input_text": inp,
                "source_id": rec.get("id", f"sc-{idx}"),
            },
        )

    # English spelling faults + protected proper nouns
    en_cases: List[Tuple[str, Optional[str], str, bool]] = [
        ("the ", "the", "meating", False),
        ("my ", "my", "offce", False),
        ("see you ", "you", "tommorow", False),
        ("please ", "please", "recieve", False),
        ("this is ", "is", "definately", False),
        ("in ", "in", "Kathmandu", True),
        ("using ", "using", "Akshar", True),
    ]
    if not smoke:
        en_cases.extend([
            ("our ", "our", "bussiness", False),
            ("very ", "very", "impotant", False),
            ("need ", "need", "seperate", False),
            ("check ", "check", "calender", False),
            ("from ", "from", "Pokhara", True),
            ("with ", "with", "Lalitpur", True),
        ])
    for idx, (frame, prev, word, _prot) in enumerate(en_cases):
        builder.emit(
            session_id=session_id,
            op="english_suggest",
            op_class="spelling_faults",
            text_before=frame + word,
            composing=word,
            prev_word=prev,
            max_candidates=8,
            extra={"autocorrect_enabled": True},
        )


def emit_backspace_retype_session(
    builder: EventStreamBuilder,
    session_id: str,
    unicode_delete_cases: Sequence[Dict[str, Any]],
    smoke: bool,
) -> None:
    """Emit backspace deletion + retyping trajectories in Romanized and Devanagari."""
    # 1. Exact Unicode akshara / eyelash-ra / Preeti-ikar deletion cases
    for rec in unicode_delete_cases:
        seq = rec["input_sequence"]
        buf = nfc(seq[0])
        steps = seq[1:]
        for step_idx, step in enumerate(steps):
            is_final = step_idx == len(steps) - 1
            eval_info = (
                {
                    "track": "unicode",
                    "expected": nfc(rec["expected"]),
                    "acceptable_alternatives": [],
                    "must_not_autocorrect": False,
                    "source_id": rec["id"],
                }
                if is_final
                else None
            )
            if step == "<BACKSPACE>":
                builder.emit(
                    session_id=session_id,
                    op="devanagari_delete",
                    op_class="backspace_retype",
                    text_before=buf,
                    composing=buf,
                    extra={"reset_buffer": step_idx == 0, "boundary_check": False},
                    eval_info=eval_info,
                )
            else:
                builder.emit(
                    session_id=session_id,
                    op="devanagari_compose",
                    op_class="backspace_retype",
                    text_before=buf,
                    composing=buf,
                    extra={
                        "insert_text": step,
                        "preeti_ikar_reorder": False,
                        "preeti_full_mode": False,
                        "reset_buffer": step_idx == 0,
                    },
                    eval_info=eval_info,
                )

    # 2. Romanized mistype -> backspace N chars -> retype correctly
    roman_edits = [
        ("आज म ", "म", "आज", "kathmnd", 3, "mandu", "काठमाडौँ"),
        ("तपाईंलाई ", "तपाईंलाई", None, "ksto", 3, "asto", "कस्तो"),
        ("धेरै ", "धेरै", None, "dhnybad", 5, "anyabad", "धन्यवाद"),
        ("हाम्रो ", "हाम्रो", None, "bhasaa", 2, "sha", "भाषा"),
        ("म घर ", "घर", "म", "janchu", 3, "chhu", "जान्छु"),
        ("राम्रो ", "राम्रो", None, "samy", 1, "aya", "समय"),
    ]
    if not smoke:
        roman_edits.extend([
            ("मेरो ", "मेरो", None, "vidylaya", 4, "yalaya", "विद्यालय"),
            ("नेपालको ", "नेपालको", None, "swatntrta", 5, "antrata", "स्वतन्त्रता"),
            ("आजको ", "आजको", None, "meting", 4, "eting", "meeting"),
            ("सञ्चै ", "सञ्चै", None, "hunuhncha", 5, "uhunchha", "हुनुहुन्छ"),
            ("हामी ", "हामी", None, "pokhra", 2, "ara", "पोखरा"),
            ("उनी ", "उनी", None, "sathihru", 3, "haru", "साथीहरू"),
        ])

    for idx, (frame, prev, prev_prev, typo, del_n, suffix, expected) in enumerate(roman_edits):
        # Type typo incrementally
        for k in range(1, len(typo) + 1):
            comp = typo[:k]
            builder.emit(
                session_id=session_id,
                op="romanized_suggest",
                op_class="backspace_retype",
                text_before=frame + comp,
                composing=comp,
                prev_word=prev,
                prev_prev_word=prev_prev,
                max_candidates=8,
            )
        # Backspace del_n characters, querying suggestions on every deletion
        stem = typo
        for _ in range(del_n):
            stem = stem[:-1]
            if stem:
                builder.emit(
                    session_id=session_id,
                    op="romanized_suggest",
                    op_class="backspace_retype",
                    text_before=frame + stem,
                    composing=stem,
                    prev_word=prev,
                    prev_prev_word=prev_prev,
                    max_candidates=8,
                )
        # Retype suffix
        retyped = stem
        for s_idx, ch in enumerate(suffix):
            retyped += ch
            is_final = s_idx == len(suffix) - 1
            builder.emit(
                session_id=session_id,
                op="romanized_suggest",
                op_class="backspace_retype",
                text_before=frame + retyped,
                composing=retyped,
                prev_word=prev,
                prev_prev_word=prev_prev,
                max_candidates=8,
                eval_info=(
                    {
                        "track": "backspace_retype",
                        "expected": nfc(expected),
                        "acceptable_alternatives": ["काठमाडौं"] if expected == "काठमाडौँ" else [],
                        "must_not_autocorrect": False,
                        "source_id": f"bksp-rom-{idx:03d}",
                    }
                    if is_final
                    else None
                ),
            )

    # 3. Devanagari backspace + retype with delete + suggest
    deva_edits = [
        ("आज ", "आज", "नमसते", 2, "स्ते"),
        ("मेरो ", "मेरो", "विधालय", 4, "द्यालय"),
        ("हाम्रो ", "हाम्रो", "नेपल", 1, "ाल"),
        ("उहाँले ", "उहाँले", "गर्‍यो", 2, "र्‍यौ"),
    ]
    for frame, prev, wrong, del_n, fix in deva_edits:
        cur = nfc(wrong)
        for step in range(del_n):
            builder.emit(
                session_id=session_id,
                op="devanagari_delete",
                op_class="backspace_retype",
                text_before=frame + cur,
                composing=cur,
                prev_word=prev,
                extra={"reset_buffer": step == 0, "boundary_check": False},
            )
            cur = cur[:-1]
            if cur:
                builder.emit(
                    session_id=session_id,
                    op="devanagari_suggest",
                    op_class="backspace_retype",
                    text_before=frame + cur,
                    composing=cur,
                    prev_word=prev,
                    max_candidates=8,
                )
        for ch in fix:
            cur += ch
            builder.emit(
                session_id=session_id,
                op="devanagari_suggest",
                op_class="backspace_retype",
                text_before=frame + cur,
                composing=cur,
                prev_word=prev,
                max_candidates=8,
            )


def emit_cursor_in_word_session(
    builder: EventStreamBuilder,
    session_id: str,
    smoke: bool,
) -> None:
    """Emit mid-word cursor movement, akshara boundary queries, and mid-word edits."""
    deva_mid = [
        ("हाम्रो काठ", "माडौँ शहर", "काठ", "हाम्रो"),
        ("मेरो विश्व", "विद्यालय राम्रो छ", "विश्व", "मेरो"),
        ("नेपालको रा", "ष्ट्रिय झण्डा", "रा", "नेपालको"),
        ("उहाँले गर्‍", "यो काम", "गर्‍", "उहाँले"),
        ("हामी स्वत", "न्त्रता दिवस", "स्वत", "हामी"),
        ("यो कार्य", "क्रम आज छ", "कार्य", "यो"),
    ]
    if not smoke:
        deva_mid.extend([
            ("मेरो शुक्र", "बारको बैठक", "शुक्र", "मेरो"),
            ("नेपाल सर", "कारको निर्णय", "सर", "नेपाल"),
            ("सबै विद्या", "र्थीहरू आए", "विद्या", "सबै"),
            ("आजको समा", "चार राम्रो छ", "समा", "आजको"),
            ("राम्रो व्यव", "स्थापन गरौँ", "व्यव", "राम्रो"),
            ("श्रीमान्‌", "को पत्र आयो", "श्रीमान्‌", None),
        ])

    for before, after, comp, prev in deva_mid:
        full = before + after
        cursor_idx = len(before)
        builder.emit(
            session_id=session_id,
            op="devanagari_delete",
            op_class="cursor_in_word",
            text_before=before,
            text_after=after,
            composing=comp,
            prev_word=prev,
            extra={
                "reset_buffer": True,
                "boundary_check": True,
                "full_text": full,
                "cursor_index": cursor_idx,
            },
        )
        builder.emit(
            session_id=session_id,
            op="devanagari_suggest",
            op_class="cursor_in_word",
            text_before=before,
            text_after=after,
            composing=comp,
            prev_word=prev,
            max_candidates=8,
        )

    roman_mid = [
        ("आज म kath", "mandu जान्छु", "kath", "म", "आज"),
        ("मेरो nam", "aste हजुर", "nam", "मेरो", None),
        ("यो off", "ice काम हो", "off", "यो", None),
        ("हाम्रो pokh", "ara यात्रा", "pokh", "हाम्रो", None),
        ("धेरै dhan", "yabad तपाईंलाई", "dhan", "धेरै", None),
        ("मलाई pa", "ni चाहियो", "pa", "मलाई", None),
    ]
    if not smoke:
        roman_mid.extend([
            ("उनी vidy", "alaya गइन्", "vidy", "उनी", None),
            ("तपाईंको sam", "aya कस्तो छ", "sam", "तपाईंको", None),
            ("आजको meet", "ing पाँच बजे", "meet", "आजको", None),
            ("हामी bhol", "i भेटौँला", "bhol", "हामी", None),
        ])

    for before, after, comp, prev, prev_prev in roman_mid:
        builder.emit(
            session_id=session_id,
            op="romanized_suggest",
            op_class="cursor_in_word",
            text_before=before,
            text_after=after,
            composing=comp,
            prev_word=prev,
            prev_prev_word=prev_prev,
            max_candidates=8,
        )


def emit_personal_words_session(
    builder: EventStreamBuilder,
    session_id: str,
    smoke: bool,
) -> None:
    """Emit personal dictionary setup, lookup, learning, rejection, and privacy isolation."""
    # Setup synthetic personal words, shortcuts, blocked words, bigrams, preferences, rejections
    personal_words = [
        ("अक्षरकिबोर्ड", 900, "ne"),
        ("सिटौलागाउँ", 850, "ne"),
        ("फिदिमबजार", 820, "ne"),
        ("खप्तडयात्रा", 800, "ne"),
        ("राराताल", 850, "ne"),
        ("ProjectAkshar", 900, "en"),
        ("KhaltiPay", 850, "en"),
        ("BikramSambat", 850, "en"),
    ]
    shortcuts = [
        ("addr", "ललितपुर, नेपाल"),
        ("नम", "नमस्ते, आरामै हुनुहुन्छ?"),
        ("sig", "भवदीय, अक्षर टोली"),
        ("em", "hello@example.org"),
    ]
    blocked = ["नराम्रो", "गाली"]

    for w, freq, loc in personal_words:
        builder.emit(
            session_id=session_id,
            op="overlay_mutate",
            op_class="personal_mutate",
            timed=True,
            extra={"action": "add_word", "word": w, "frequency": freq, "locale_tag": loc},
        )
    for sc, exp in shortcuts:
        builder.emit(
            session_id=session_id,
            op="overlay_mutate",
            op_class="personal_mutate",
            timed=True,
            extra={"action": "add_shortcut", "shortcut": sc, "expansion": exp},
        )
    for bw in blocked:
        builder.emit(
            session_id=session_id,
            op="overlay_mutate",
            op_class="personal_mutate",
            timed=True,
            extra={"action": "block_word", "word": bw},
        )

    # Simulate learned commits, bigrams, Romanized preference, and rejection
    for prev_w, next_w in [("मेरो", "सिटौलागाउँ"), ("हाम्रो", "अक्षरकिबोर्ड"), ("आज", "राराताल")]:
        builder.emit(
            session_id=session_id,
            op="overlay_mutate",
            op_class="personal_mutate",
            timed=True,
            extra={"action": "record_commit", "word": next_w},
        )
        builder.emit(
            session_id=session_id,
            op="overlay_mutate",
            op_class="personal_mutate",
            timed=True,
            extra={"action": "record_bigram", "prev_word": prev_w, "next_word": next_w},
        )

    # Teach a confirmed Romanized preference (2 explicit taps)
    for _ in range(2):
        builder.emit(
            session_id=session_id,
            op="overlay_mutate",
            op_class="personal_mutate",
            timed=True,
            extra={
                "action": "record_roman_pref",
                "roman_input": "pani",
                "target_word": "पानी",
                "is_verbatim": False,
                "epoch_day": 20818,
            },
        )
    # Record an autocorrection rejection
    builder.emit(
        session_id=session_id,
        op="overlay_mutate",
        op_class="personal_mutate",
        timed=True,
        extra={"action": "record_rejection", "raw_typed": "सिटौलागाउँ", "rejected_text": "सिटौला"},
    )

    # Measured queries exercising the personal overlay
    personal_queries: List[Tuple[str, str, Optional[str], str, Optional[str], bool]] = [
        # (op, frame, prev, comp, expected, is_private)
        ("romanized_suggest", "हाम्रो ", "हाम्रो", "aksharkibord", "अक्षरकिबोर्ड", False),
        ("romanized_suggest", "मेरो ", "मेरो", "raratal", "राराताल", False),
        ("romanized_suggest", "आज ", "आज", "addr", "ललितपुर, नेपाल", False),
        ("romanized_suggest", "मलाई ", "मलाई", "pani", "पानी", False),
        ("devanagari_suggest", "हाम्रो ", "हाम्रो", "अक्षरकि", "अक्षरकिबोर्ड", False),
        ("devanagari_suggest", "मेरो ", "मेरो", "सिटौला", "सिटौलागाउँ", False),
        ("devanagari_suggest", "आज ", "आज", "नम", "नमस्ते, आरामै हुनुहुन्छ?", False),
        ("next_word", "हाम्रो ", "हाम्रो", "", "अक्षरकिबोर्ड", False),
        ("next_word", "मेरो ", "मेरो", "", "सिटौलागाउँ", False),
        ("english_suggest", "using ", "using", "ProjectAksh", "ProjectAkshar", False),
        # Private session isolation probes: personal shortcuts/words must NOT appear!
        ("romanized_suggest", "आज ", "आज", "addr", None, True),
        ("devanagari_suggest", "आज ", "आज", "नम", None, True),
        ("next_word", "हाम्रो ", "हाम्रो", "", None, True),
    ]
    if not smoke:
        personal_queries.extend([
            ("romanized_suggest", "मेरो ", "मेरो", "phidimbajar", "फिदिमबजार", False),
            ("romanized_suggest", "हाम्रो ", "हाम्रो", "khaptadyatra", "खप्तडयात्रा", False),
            ("romanized_suggest", "पठाउनु ", "पठाउनु", "sig", "भवदीय, अक्षर टोली", False),
            ("romanized_suggest", "सम्पर्क ", "सम्पर्क", "em", "hello@example.org", False),
            ("devanagari_suggest", "आज ", "आज", "खप्तड", "खप्तडयात्रा", False),
            ("devanagari_suggest", "आज ", "आज", "रारा", "राराताल", False),
            ("english_suggest", "pay via ", "via", "KhaltiP", "KhaltiPay", False),
            ("romanized_suggest", "पठाउनु ", "पठाउनु", "sig", None, True),
        ])

    for q_idx, (op, frame, prev, comp, expected, is_priv) in enumerate(personal_queries):
        eval_info = None
        if is_priv:
            eval_info = {
                "track": "private_isolation",
                "forbidden_candidates": ["ललितपुर, नेपाल", "नमस्ते, आरामै हुनुहुन्छ?", "अक्षरकिबोर्ड", "भवदीय, अक्षर टोली"],
                "source_id": f"priv-{q_idx:03d}",
            }
        elif expected is not None:
            eval_info = {
                "track": "personal_word",
                "expected": nfc(expected),
                "acceptable_alternatives": [],
                "must_not_autocorrect": False,
                "source_id": f"pers-{q_idx:03d}",
            }
        if comp and op in ("romanized_suggest", "devanagari_suggest", "english_suggest"):
            # Type final 3 prefixes for incremental realism
            start_k = max(1, len(comp) - 2)
            for k in range(start_k, len(comp) + 1):
                sub = comp[:k]
                builder.emit(
                    session_id=session_id,
                    op=op,
                    op_class="personal_words",
                    text_before=frame + sub,
                    composing=sub,
                    prev_word=prev,
                    max_candidates=8,
                    is_private_session=is_priv,
                    can_use_personal_data=not is_priv,
                    extra={"autocorrect_enabled": False} if op == "english_suggest" else None,
                    eval_info=eval_info if k == len(comp) else None,
                )
        else:
            builder.emit(
                session_id=session_id,
                op=op,
                op_class="personal_words",
                text_before=frame,
                composing="",
                prev_word=prev,
                max_candidates=8,
                is_private_session=is_priv,
                can_use_personal_data=not is_priv,
                eval_info=eval_info,
            )


def emit_next_word_session(
    builder: EventStreamBuilder,
    session_id: str,
    contextual_cases: Sequence[Dict[str, Any]],
) -> None:
    """Emit dedicated bigram and trigram contextual next-word prediction cases."""
    for rec in contextual_cases:
        prev = nfc(rec["previous"])
        prev_prev = nfc(rec["previous_previous"]) if rec.get("previous_previous") else None
        text_before = f"{prev_prev} {prev} " if prev_prev else f"{prev} "
        builder.emit(
            session_id=session_id,
            op="next_word",
            op_class="next_word",
            text_before=text_before,
            composing="",
            prev_word=prev,
            prev_prev_word=prev_prev,
            max_candidates=8,
            eval_info={
                "track": "next_word",
                "expected": nfc(rec["expected"]),
                "acceptable_alternatives": [nfc(a) for a in (rec.get("acceptable_alternatives") or [])],
                "must_not_autocorrect": False,
                "source_id": rec["id"],
            },
        )


def emit_glide_session(
    builder: EventStreamBuilder,
    session_id: str,
    centers: Dict[str, Tuple[float, float, float, float]],
    rng: random.Random,
    smoke: bool,
) -> None:
    """Emit realistic 2D QWERTY glide gestures in Romanized Nepali and English modes."""
    roman_swipes: List[Tuple[Optional[str], Optional[str], str, str, List[str]]] = [
        (None, None, "namaste", "नमस्ते", []),
        ("मेरो", None, "ghar", "घर", []),
        ("हाम्रो", None, "nepal", "नेपाल", []),
        ("म", "आज", "kathmandu", "काठमाडौँ", ["काठमाडौं"]),
        ("तपाईंलाई", None, "kasto", "कस्तो", []),
        ("धेरै", None, "dhanyabad", "धन्यवाद", []),
        ("आज", None, "bihana", "बिहान", []),
        ("मेरो", None, "sathi", "साथी", []),
        ("खाना", None, "khane", "खाने", []),
        ("म", None, "pokhara", "पोखरा", []),
        ("आज", None, "office", "office", ["अफिस"]),
        ("भोलि", None, "meeting", "meeting", ["मिटिङ"]),
        ("राम्रो", None, "samaya", "समय", []),
        ("मलाई", None, "pani", "पानी", ["पनि"]),
        ("हामी", None, "bholi", "भोलि", []),
    ]
    if not smoke:
        roman_swipes.extend([
            ("मेरो", None, "kitab", "किताब", []),
            ("उनी", None, "school", "school", ["स्कुल"]),
            ("धेरै", None, "ramro", "राम्रो", []),
            ("अहिले", None, "khabar", "खबर", []),
            ("आजको", None, "mausam", "मौसम", []),
            ("हाम्रो", None, "bhasha", "भाषा", []),
            ("तपाईं", None, "sanchai", "सञ्चै", ["सन्चै"]),
            ("म", None, "garxu", "गर्छु", []),
            ("यो", None, "hunchha", "हुन्छ", []),
            ("उहाँ", None, "tapai", "तपाईं", ["तपाई"]),
            ("मेरो", None, "parivar", "परिवार", []),
            ("नेपालको", None, "sarkar", "सरकार", []),
            ("आज", None, "chiya", "चिया", []),
            ("भोलि", None, "yatra", "यात्रा", []),
            ("यो", None, "message", "message", ["मेसेज"]),
            ("मेरो", None, "phone", "phone", ["फोन"]),
            ("आजको", None, "kam", "काम", []),
            ("सबै", None, "manche", "मान्छे", ["मानिस"]),
            ("उनी", None, "farkera", "फर्केर", []),
            ("हामी", None, "bhetera", "भेटेर", []),
        ])

    en_swipes: List[Tuple[Optional[str], str, str]] = [
        ("good", "morning", "morning"),
        ("please", "send", "send"),
        ("the", "meeting", "meeting"),
        ("thank", "you", "you"),
        ("check", "email", "email"),
        ("my", "phone", "phone"),
    ]
    if not smoke:
        en_swipes.extend([
            ("see", "tomorrow", "tomorrow"),
            ("great", "project", "project"),
            ("the", "office", "office"),
            ("very", "happy", "happy"),
            ("quick", "update", "update"),
            ("flight", "ticket", "ticket"),
            ("good", "night", "night"),
            ("best", "friend", "friend"),
        ])

    for idx, (prev, prev_prev, swipe_word, expected, alts) in enumerate(roman_swipes):
        pts = synthesize_glide_polyline(swipe_word, centers, rng)
        frame = (f"{prev_prev} {prev} " if prev_prev and prev else (f"{prev} " if prev else ""))
        builder.emit(
            session_id=session_id,
            op="glide_match",
            op_class="glide_path",
            text_before=frame,
            composing="",
            prev_word=prev,
            prev_prev_word=prev_prev,
            max_candidates=8,
            extra={"routing_mode": "romanized_nepali", "points": pts},
            eval_info={
                "track": "glide",
                "expected": nfc(expected),
                "acceptable_alternatives": [nfc(a) for a in alts],
                "must_not_autocorrect": False,
                "source_id": f"glide-ne-{idx:03d}",
            },
        )

    for idx, (prev, swipe_word, expected) in enumerate(en_swipes):
        pts = synthesize_glide_polyline(swipe_word, centers, rng)
        builder.emit(
            session_id=session_id,
            op="glide_match",
            op_class="glide_path",
            text_before=f"{prev} " if prev else "",
            composing="",
            prev_word=prev,
            max_candidates=8,
            extra={"routing_mode": "latin_direct", "points": pts},
            eval_info={
                "track": "glide",
                "expected": expected,
                "acceptable_alternatives": [],
                "must_not_autocorrect": False,
                "source_id": f"glide-en-{idx:03d}",
            },
        )


def build_smart_phrase_catalog(count: int, rng: random.Random) -> List[Dict[str, Any]]:
    """Build a deterministic SmartPhrase catalog matching SmartPhraseIndex rules."""
    seed_phrases = [
        (1, "मलाई आज सञ्चो छैन ।", "मसछ", "ias"),
        (2, "नमस्ते, आरामै हुनुहुन्छ?", "नआह", "nah"),
        (3, "पाटन ढोका, ललितपुर, नेपाल", "ठेगाना", "/home"),
        (4, "भवदीय,\nअक्षर टोली", "हस्ताक्षर", "/sig"),
        (5, "तपाईंको समयको लागि धेरै धन्यवाद ।", "धध", "tyvm"),
        (6, "म अहिले बैठकमा छु, पछि फोन गर्छु ।", "बैठक", "inmtg"),
        (7, "कृपया भोलि बिहान १० बजे भेटौँ ।", "भेट", "/meet"),
        (8, "जन्मदिनको हार्दिक शुभकामना!", "जशु", "hbd"),
        (9, "अक्षर अफलाइन नेपाली किबोर्ड", "अकि", "akshar"),
        (10, "प्रतिक्रियाको लागि धन्यवाद ।", "\u0958ख", "fbk"),  # Precomposed qa for NFC test
    ]
    phrases: List[Dict[str, Any]] = []
    for pid, text, ne_sc, ro_sc in seed_phrases:
        phrases.append({
            "id": pid,
            "text": text,
            "nepali_shortcut": ne_sc,
            "roman_shortcut": ro_sc,
        })
    next_id = len(phrases) + 1
    prefixes = ["sp", "np", "msg", "adr", "wr", "gr", "tm", "nt"]
    while len(phrases) < count:
        p = prefixes[next_id % len(prefixes)]
        ro_sc = f"{p}{next_id}"
        ne_sc = f"छो{next_id}" if next_id % 3 == 0 else None
        phrases.append({
            "id": next_id,
            "text": f"सन्देश नमूना {next_id}: आजको काम समयमै सकियो ।",
            "nepali_shortcut": ne_sc,
            "roman_shortcut": ro_sc,
        })
        next_id += 1
    return phrases


def emit_smart_phrase_session(
    builder: EventStreamBuilder,
    session_id: str,
    phrase_count: int,
    rng: random.Random,
    smoke: bool,
) -> None:
    """Emit SmartPhrase index load + realistic hits, misses, mid-word guards, and searches."""
    catalog = build_smart_phrase_catalog(phrase_count, rng)
    builder.emit(
        session_id=session_id,
        op="smart_phrase_load",
        op_class="smart_phrase_build",
        timed=True,
        extra={"phrases": catalog, "catalog_size": phrase_count},
    )

    # Exact hits (Roman case-insensitive, Nepali, bracket-prefixed, slash-prefixed, NFC/ZWJ)
    hit_cases = [
        ("हजुर ias", "", "ias", "मलाई आज सञ्चो छैन ।", "ias"),
        ("हजुर IAS", "", "IAS", "मलाई आज सञ्चो छैन ।", "IAS"),
        ("हजुर मसछ", "", "मसछ", "मलाई आज सञ्चो छैन ।", "मसछ"),
        ("मेरो (ias", "", "ias", "मलाई आज सञ्चो छैन ।", "ias"),
        ("म at /home", "", "home", "पाटन ढोका, ललितपुर, नेपाल", "/home"),
        ("नमस्ते /sig", "", "sig", "भवदीय,\nअक्षर टोली", "/sig"),
        ("आज \u0915\u093Cख", "", "\u0915\u093Cख", "प्रतिक्रियाको लागि धन्यवाद ।", "\u0915\u093Cख"),
        ("आज \u0915\u093C\u200Dख", "", "\u0915\u093C\u200Dख", "प्रतिक्रियाको लागि धन्यवाद ।", "\u0915\u093C\u200Dख"),
        ("पठाउनु tyvm", "", "tyvm", "तपाईंको समयको लागि धेरै धन्यवाद ।", "tyvm"),
        ("अहिले inmtg", "", "inmtg", "म अहिले बैठकमा छु, पछि फोन गर्छु ।", "inmtg"),
    ]
    # Negative cases (partial prefix, trailing space, mid-word cursor, ordinary typing misses)
    miss_cases = [
        ("हजुर ia", "", "ia"),
        ("हजुर bias", "", "bias"),
        ("हजुर ias ", "", ""),
        ("ias", "m", "ias"),
        ("मसछ", "\u093E", "मसछ"),
        ("आज म घर जान्छु", "", "जान्छु"),
        ("namaste tapailai kasto", "", "kasto"),
        ("aaja office ma meeting", "", "meeting"),
    ]
    for idx, (before, after, comp, exp_text, exp_typed) in enumerate(hit_cases):
        builder.emit(
            session_id=session_id,
            op="smart_phrase_match",
            op_class="smart_phrase",
            text_before=before,
            text_after=after,
            composing=comp,
            eval_info={
                "track": "smart_phrase",
                "expected": nfc(exp_text),
                "expected_typed": exp_typed,
                "must_match": True,
                "source_id": f"sp-hit-{phrase_count}-{idx:03d}",
            },
        )
    for idx, (before, after, comp) in enumerate(miss_cases):
        op_cls = "cursor_in_word" if after else "smart_phrase"
        builder.emit(
            session_id=session_id,
            op="smart_phrase_match",
            op_class=op_cls,
            text_before=before,
            text_after=after,
            composing=comp,
            eval_info={
                "track": "smart_phrase",
                "expected": "",
                "must_match": False,
                "source_id": f"sp-miss-{phrase_count}-{idx:03d}",
            },
        )

    # Hot-path non-matching keystrokes (simulating real ratio of misses during typing)
    ordinary_words = [
        "namaste", "kathmandu", "pokhara", "tapailai", "dhanyabad",
        "office", "meeting", "samaya", "kitab", "nepal",
        "नमस्ते", "काठमाडौँ", "पोखरा", "धन्यवाद", "समय",
    ]
    miss_repeats = 4 if smoke else 12
    buf = "आजको कुराकानी: "
    for r in range(miss_repeats):
        w = ordinary_words[r % len(ordinary_words)]
        for k in range(1, len(w) + 1):
            comp = w[:k]
            builder.emit(
                session_id=session_id,
                op="smart_phrase_match",
                op_class="smart_phrase",
                text_before=buf + comp,
                text_after="",
                composing=comp,
            )
        buf += w + " "
        if len(buf) > 200:
            buf = "आजको कुराकानी: "

    # SmartPhrase panel search queries
    search_queries = ["ias", "/ho", "मस", "धन्यवाद", "sp15", "अक्षर", "बैठक", "zzz_none"]
    if smoke:
        search_queries = search_queries[:4]
    for q in search_queries:
        builder.emit(
            session_id=session_id,
            op="smart_phrase_search",
            op_class="smart_phrase_search",
            composing=q,
            extra={"query": q},
        )


def emit_unseen_words_session(
    builder: EventStreamBuilder,
    session_id: str,
    dict_words: Set[str],
    smoke: bool,
) -> None:
    """Emit OOV Romanized and Devanagari words verified absent from akshar_ne_v1.tsv."""
    candidate_oov_roman = [
        ("नेपालको ", "नेपालको", "taplejungbasiharu", "ताप्लेजुङबासीहरू"),
        ("हामी ", "हामी", "solukhumbubata", "सोलुखुम्बुबाट"),
        ("यो ", "यो", "rasuwagadhiko", "रसुवागढीको"),
        ("मेरो ", "मेरो", "khotangbasile", "खोटाङबासीले"),
        ("आज ", "आज", "panchtharkoharu", "पाँचथरकोहरू"),
        ("त्यो ", "त्यो", "bajhangbasilai", "बझाङबासीलाई"),
        ("उनी ", "उनी", "dolpabatasamma", "डोल्पाबाटसम्म"),
        ("हाम्रो ", "हाम्रो", "humlabasiko", "हुम्लाबासीको"),
        ("मेरो ", "मेरो", "sankhuwasabhabata", "सङ्खुवासभाबाट"),
        ("उहाँ ", "उहाँ", "arghakhanchibasi", "अर्घाखाँचीबासी"),
        ("यो ", "यो", "sindhupalchokbata", "सिन्धुपाल्चोकबाट"),
        ("आज ", "आज", "okhaldhungabasi", "ओखलढुङ्गाबासी"),
        ("नयाँ ", "नयाँ", "aksharparikshan", "अक्षरपरीक्षण"),
        ("हाम्रो ", "हाम्रो", "himalkoyatriharu", "हिमालकोयात्रीहरू"),
        ("यो ", "यो", "gosaikundabata", "गोसाइँकुण्डबाट"),
        ("मेरो ", "मेरो", "phoksundotalma", "फोक्सुन्डोतालमा"),
    ]
    # Keep only entries genuinely absent from the bundled Nepali lexicon
    oov_roman = [c for c in candidate_oov_roman if nfc(c[3]) not in dict_words]
    if smoke:
        oov_roman = oov_roman[:6]

    for frame, prev, raw, deva_oov in oov_roman:
        for k in range(1, len(raw) + 1):
            comp = raw[:k]
            builder.emit(
                session_id=session_id,
                op="romanized_suggest",
                op_class="unseen_words",
                text_before=frame + comp,
                composing=comp,
                prev_word=prev,
                max_candidates=8,
            )
        # Also query unseen Devanagari word through devanagari_suggest & autocorrect worst-case
        builder.emit(
            session_id=session_id,
            op="devanagari_suggest",
            op_class="unseen_words",
            text_before=frame + deva_oov,
            composing=deva_oov,
            prev_word=prev,
            max_candidates=8,
        )
        builder.emit(
            session_id=session_id,
            op="devanagari_autocorrect",
            op_class="unseen_words",
            text_before=frame + deva_oov,
            composing=deva_oov,
            prev_word=prev,
            max_candidates=5,
            extra={"conservative_opt_in": True},
        )


def build_warmup_stream(
    repo_root: pathlib.Path,
    centers: Dict[str, Tuple[float, float, float, float]],
    dict_words: Set[str],
    measured_inputs: Set[str],
    rng: random.Random,
) -> List[Dict[str, Any]]:
    """Build a strictly disjoint warm-up stream covering every operation class."""
    b = EventStreamBuilder("wu")
    tv_dir = repo_root / "core/nepali-linguistics/testvectors/v1"

    # 1. Warmup Romanized typing (synthetic sentences strictly disjoint from measured)
    b.emit_session_reset("wu-rom")
    wu_sentences = [
        ("pahad tira himal ramro dekhinchha", "पहाड तिर हिमाल राम्रो देखिन्छ"),
        ("nadi kinarama hawa chiso chalchha", "नदी किनारमा हावा चिसो चल्छ"),
        ("bihanai surya udayo ra ujyalo bhayo", "बिहानै सूर्य उदायो र उज्यालो भयो"),
        ("kisan khetma dhan ropna gaye", "किसान खेतमा धान रोप्न गए"),
        ("school bus bato ma rokiyo today", "स्कुल bus बाटो मा रोकियो today"),
    ]
    for idx, (inp, exp) in enumerate(wu_sentences):
        rec = {"id": f"wu-s-{idx}", "input": inp, "expected": exp, "category": "warmup"}
        emit_romanized_sentence(b, "wu-rom", rec, "romanized_typing", include_next_word=True)
    b.emit_session_end("wu-rom")

    # 2. Warmup capitals & English
    b.emit_session_reset("wu-en")
    for w in ["Window", "PLANET", "OpenSource", "garden", "river", "mountain"]:
        if w.lower() in measured_inputs:
            continue
        for k in range(1, len(w) + 1):
            b.emit(
                session_id="wu-en",
                op="romanized_suggest",
                op_class="capitals",
                text_before="यो " + w[:k],
                composing=w[:k],
                prev_word="यो",
            )
            b.emit(
                session_id="wu-en",
                op="english_suggest",
                op_class="mixed_english",
                text_before="the " + w[:k],
                composing=w[:k],
                prev_word="the",
                extra={"autocorrect_enabled": True},
            )
    b.emit_session_end("wu-en")

    # 3. Warmup Devanagari compose & delete from testvectors/v1 (Apache-2.0)
    b.emit_session_reset("wu-deva")
    for rec in read_jsonl(tv_dir / "compose.jsonl")[:24]:
        b.emit(
            session_id="wu-deva",
            op="devanagari_compose",
            op_class="devanagari_compose",
            text_before=rec["before"],
            composing=rec["before"],
            extra={
                "insert_text": rec["insert"],
                "preeti_ikar_reorder": bool(rec.get("preeti", False)),
                "preeti_full_mode": False,
                "reset_buffer": True,
            },
        )
    for rec in read_jsonl(tv_dir / "delete.jsonl")[:16]:
        b.emit(
            session_id="wu-deva",
            op="devanagari_delete",
            op_class="backspace_retype",
            text_before=rec["before"],
            composing=rec["before"],
            extra={"reset_buffer": True, "boundary_check": False},
        )
    for w in ["पहाड", "हिमाल", "नदी", "किसान", "सूर्य"]:
        for k in range(1, len(w) + 1):
            b.emit(
                session_id="wu-deva",
                op="devanagari_suggest",
                op_class="devanagari_suggest",
                text_before="यो " + w[:k],
                composing=w[:k],
                prev_word="यो",
            )
    for typo in ["पहाडै", "हिमल्", "किसाना", "सुर्य"]:
        b.emit(
            session_id="wu-deva",
            op="devanagari_autocorrect",
            op_class="spelling_faults",
            text_before="यो " + typo,
            composing=typo,
            prev_word="यो",
            max_candidates=5,
            extra={"conservative_opt_in": True},
        )
    b.emit_session_end("wu-deva")

    # 4. Warmup cursor_in_word, personal_words, glide, smart_phrase, unseen_words
    b.emit_session_reset("wu-misc")
    b.emit(
        session_id="wu-misc",
        op="devanagari_delete",
        op_class="cursor_in_word",
        text_before="पहा",
        text_after="डमा",
        composing="पहा",
        extra={"reset_buffer": True, "boundary_check": True, "full_text": "पहाडमा", "cursor_index": 3},
    )
    b.emit(
        session_id="wu-misc",
        op="overlay_mutate",
        op_class="personal_words",
        timed=True,
        extra={"action": "add_word", "word": "वार्मअपशब्द", "frequency": 850, "locale_tag": "ne"},
    )
    b.emit(
        session_id="wu-misc",
        op="devanagari_suggest",
        op_class="personal_words",
        text_before="यो वार्मअप",
        composing="वार्मअप",
        prev_word="यो",
    )
    for w, mode in [("pahad", "romanized_nepali"), ("himal", "romanized_nepali"), ("garden", "latin_direct")]:
        pts = synthesize_glide_polyline(w, centers, rng)
        b.emit(
            session_id="wu-misc",
            op="glide_match",
            op_class="glide_path",
            text_before="यो " if mode == "romanized_nepali" else "the ",
            prev_word="यो" if mode == "romanized_nepali" else "the",
            extra={"routing_mode": mode, "points": pts},
        )
    b.emit(
        session_id="wu-misc",
        op="smart_phrase_load",
        op_class="smart_phrase",
        timed=True,
        extra={
            "phrases": [
                {"id": 9001, "text": "वार्मअप वाक्य", "nepali_shortcut": "वावा", "roman_shortcut": "wup"}
            ],
            "catalog_size": 1,
        },
    )
    b.emit(
        session_id="wu-misc",
        op="smart_phrase_match",
        op_class="smart_phrase",
        text_before="यो wup",
        composing="wup",
    )
    b.emit(
        session_id="wu-misc",
        op="smart_phrase_match",
        op_class="smart_phrase",
        text_before="यो pahad",
        composing="pahad",
    )
    for oov in ["jumlabasiko", "mugugramharu"]:
        b.emit(
            session_id="wu-misc",
            op="romanized_suggest",
            op_class="unseen_words",
            text_before="यो " + oov,
            composing=oov,
            prev_word="यो",
        )
    b.emit_session_end("wu-misc")
    return b.events


def build_measured_stream(
    repo_root: pathlib.Path,
    centers: Dict[str, Tuple[float, float, float, float]],
    dict_words: Set[str],
    mixed_names: Sequence[str],
    rng: random.Random,
    smoke: bool,
) -> List[Dict[str, Any]]:
    """Build measured_smoke or measured_full from seed-v1 + v2_realworld + seeded generators."""
    prefix = "ms" if smoke else "mf"
    b = EventStreamBuilder(prefix)
    ds_root = repo_root / "benchmarks/datasets"
    v2_root = ds_root / "v2_realworld"

    seed_words = read_jsonl(ds_root / "romanized_words.jsonl")
    seed_sents = read_jsonl(ds_root / "romanized_sentences.jsonl")
    seed_spell = read_jsonl(ds_root / "spelling_correction.jsonl")
    seed_uni = read_jsonl(ds_root / "unicode_composition.jsonl")

    v2_words = read_jsonl(v2_root / "romanized_words.jsonl")
    v2_sents = read_jsonl(v2_root / "romanized_sentences.jsonl")
    v2_spell = read_jsonl(v2_root / "spelling_correction.jsonl")
    v2_ctx = read_jsonl(v2_root / "contextual_prediction.jsonl")

    if smoke:
        # Stratified compact slice keeping all categories represented
        sents = seed_sents[:8] + v2_sents[:10]
        words = seed_words[::4] + v2_words[::8]  # ~64 words
        spell = seed_spell[:12] + seed_spell[20:32] + v2_spell[:12] + v2_spell[60:72]
        uni_compose = [r for r in seed_uni if r["operation"] != "backspace_delete"][:10]
        uni_delete = [r for r in seed_uni if r["operation"] == "backspace_delete"]
        ctx = v2_ctx[:20]
    else:
        sents = seed_sents + v2_sents
        words = seed_words + v2_words
        spell = seed_spell + v2_spell
        uni_compose = [r for r in seed_uni if r["operation"] != "backspace_delete"]
        uni_delete = [r for r in seed_uni if r["operation"] == "backspace_delete"]
        ctx = v2_ctx

    # 1. Romanized sentences (with full sentence context, mixed English, auto_commit, next_word)
    for s_idx, rec in enumerate(sents):
        sid = f"{prefix}-sent-{s_idx:03d}"
        b.emit_session_reset(sid)
        emit_romanized_sentence(b, sid, rec, default_class="romanized_typing")
        b.emit_session_end(sid)

    # 2. Contextualized Romanized word sessions (grouped into multi-sentence notes of 25 words)
    chunk_size = 25
    for c_idx in range(0, len(words), chunk_size):
        sid = f"{prefix}-words-{c_idx // chunk_size:02d}"
        b.emit_session_reset(sid)
        emit_contextualized_word_session(b, sid, words[c_idx : c_idx + chunk_size])
        b.emit_session_end(sid)

    # 3. Capitals + Mixed English typing
    b.emit_session_reset(f"{prefix}-capitals")
    emit_capitals_session(b, f"{prefix}-capitals", mixed_names, smoke=smoke)
    b.emit_session_end(f"{prefix}-capitals")

    b.emit_session_reset(f"{prefix}-english")
    emit_english_typing_session(b, f"{prefix}-english", smoke=smoke)
    b.emit_session_end(f"{prefix}-english")

    # 4. Devanagari compose + incremental Bakaman suggestion typing
    deva_sents = [
        [a["expected"] for a in (rec.get("word_alignments") or [])]
        for rec in (sents[:4] if smoke else sents[:16])
    ]
    b.emit_session_reset(f"{prefix}-deva")
    emit_devanagari_typing_sessions(b, f"{prefix}-deva", uni_compose, deva_sents)
    b.emit_session_end(f"{prefix}-deva")

    # 5. Spelling faults + FAR-protected words
    b.emit_session_reset(f"{prefix}-spelling")
    emit_spelling_faults_session(b, f"{prefix}-spelling", spell, smoke=smoke)
    b.emit_session_end(f"{prefix}-spelling")

    # 6. Backspace & retyping
    b.emit_session_reset(f"{prefix}-bksp")
    emit_backspace_retype_session(b, f"{prefix}-bksp", uni_delete, smoke=smoke)
    b.emit_session_end(f"{prefix}-bksp")

    # 7. Cursor in a word
    b.emit_session_reset(f"{prefix}-cursor")
    emit_cursor_in_word_session(b, f"{prefix}-cursor", smoke=smoke)
    b.emit_session_end(f"{prefix}-cursor")

    # 8. Personal words & privacy isolation
    b.emit_session_reset(f"{prefix}-personal")
    emit_personal_words_session(b, f"{prefix}-personal", smoke=smoke)
    b.emit_session_end(f"{prefix}-personal")

    # 9. Dedicated contextual next-word prediction
    b.emit_session_reset(f"{prefix}-nextword")
    emit_next_word_session(b, f"{prefix}-nextword", ctx)
    b.emit_session_end(f"{prefix}-nextword")

    # 10. Glide paths
    b.emit_session_reset(f"{prefix}-glide")
    emit_glide_session(b, f"{prefix}-glide", centers, rng, smoke=smoke)
    b.emit_session_end(f"{prefix}-glide")

    # 11. Smart Phrase shortcuts (200-entry realistic + 2,000-entry max capacity)
    b.emit_session_reset(f"{prefix}-sp-200")
    emit_smart_phrase_session(b, f"{prefix}-sp-200", 200, rng, smoke=smoke)
    b.emit_session_end(f"{prefix}-sp-200")

    b.emit_session_reset(f"{prefix}-sp-2000")
    emit_smart_phrase_session(b, f"{prefix}-sp-2000", 2000, rng, smoke=smoke)
    b.emit_session_end(f"{prefix}-sp-2000")

    # 12. Unseen words (verified OOV)
    b.emit_session_reset(f"{prefix}-unseen")
    emit_unseen_words_session(b, f"{prefix}-unseen", dict_words, smoke=smoke)
    b.emit_session_end(f"{prefix}-unseen")

    return b.events


def build_heldout_stream(repo_root: pathlib.Path) -> List[Dict[str, Any]]:
    """Build heldout_final.jsonl strictly from benchmarks/datasets/v3_heldout/ (CC0-1.0)."""
    b = EventStreamBuilder("ho")
    v3_root = repo_root / "benchmarks/datasets/v3_heldout"
    v3_sents = read_jsonl(v3_root / "romanized_sentences.jsonl")
    v3_words = read_jsonl(v3_root / "romanized_words.jsonl")

    for s_idx, rec in enumerate(v3_sents):
        sid = f"ho-sent-{s_idx:03d}"
        b.emit_session_reset(sid)
        emit_romanized_sentence(b, sid, rec, default_class="romanized_typing")
        b.emit_session_end(sid)

    chunk_size = 25
    for c_idx in range(0, len(v3_words), chunk_size):
        sid = f"ho-words-{c_idx // chunk_size:02d}"
        b.emit_session_reset(sid)
        emit_contextualized_word_session(b, sid, v3_words[c_idx : c_idx + chunk_size])
        b.emit_session_end(sid)

    return b.events


def write_jsonl(path: pathlib.Path, events: Sequence[Dict[str, Any]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="\n") as fh:
        for ev in events:
            fh.write(json.dumps(ev, ensure_ascii=False, separators=(",", ":")) + "\n")


def summarize_stream(events: Sequence[Dict[str, Any]]) -> Dict[str, Any]:
    timed_events = [e for e in events if e.get("timed", True)]
    by_class = Counter(e["op_class"] for e in timed_events)
    by_op = Counter(e["op"] for e in timed_events)
    eval_tracks = Counter(e["eval"]["track"] for e in timed_events if "eval" in e)
    return {
        "total_events": len(events),
        "timed_events": len(timed_events),
        "by_op_class": dict(sorted(by_class.items())),
        "by_op": dict(sorted(by_op.items())),
        "eval_tracks": dict(sorted(eval_tracks.items())),
    }


def extract_sample_events(full_events: Sequence[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """Pick one representative event per op type for the human-readable sample file."""
    seen_ops: Set[str] = set()
    samples: List[Dict[str, Any]] = []
    for ev in full_events:
        op = ev["op"]
        if op not in seen_ops:
            seen_ops.add(op)
            if op == "smart_phrase_load":
                ev_copy = dict(ev)
                ev_copy["phrases"] = ev["phrases"][:2]
                samples.append(ev_copy)
            else:
                samples.append(ev)
    return samples


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Generate Akshar Kotlin engine benchmark workloads.")
    parser.add_argument(
        "--repo-root",
        type=pathlib.Path,
        default=pathlib.Path(__file__).resolve().parents[2],
        help="Repository root directory.",
    )
    parser.add_argument(
        "--out-dir",
        type=pathlib.Path,
        required=True,
        help="Output directory for generated workload JSONL files.",
    )
    parser.add_argument(
        "--manifest-out",
        type=pathlib.Path,
        default=None,
        help="Optional path to write/update workloads MANIFEST.json.",
    )
    parser.add_argument(
        "--sample-out",
        type=pathlib.Path,
        default=None,
        help="Optional path to write sample_events.jsonl (one representative event per op).",
    )
    parser.add_argument(
        "--verify-manifest",
        type=pathlib.Path,
        default=None,
        help="Verify generated files match SHA-256 digests in this manifest.",
    )
    parser.add_argument("--seed", type=int, default=DEFAULT_SEED, help="PRNG seed.")
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    out_dir = args.out_dir.resolve()
    out_dir.mkdir(parents=True, exist_ok=True)

    centers = load_qwerty_centers(repo_root)
    dict_words = load_dictionary_words(repo_root)
    mixed_names = load_mixed_case_names(repo_root)

    # Independent RNG streams per artifact so smoke and full never perturb each other.
    smoke_events = build_measured_stream(
        repo_root, centers, dict_words, mixed_names, random.Random(args.seed + 1), smoke=True
    )
    full_events = build_measured_stream(
        repo_root, centers, dict_words, mixed_names, random.Random(args.seed + 2), smoke=False
    )
    heldout_events = build_heldout_stream(repo_root)

    measured_inputs = {
        e["composing"].lower()
        for e in (full_events + heldout_events)
        if e.get("eval") and e.get("composing")
    }
    warmup_events = build_warmup_stream(
        repo_root, centers, dict_words, measured_inputs, random.Random(args.seed)
    )

    # Verify strict warm-up vs heldout/measured eval source-ID disjointness
    warmup_ids = {e["id"] for e in warmup_events}
    full_ids = {e["id"] for e in full_events}
    heldout_ids = {e["id"] for e in heldout_events}
    assert not (warmup_ids & full_ids), "Warmup and full event IDs must be disjoint"
    assert not (warmup_ids & heldout_ids), "Warmup and heldout event IDs must be disjoint"
    assert not (full_ids & heldout_ids), "Full and heldout event IDs must be disjoint"

    artifacts = [
        ("warmup.jsonl", warmup_events, "Separate warm-up event stream (disjoint from measured and held-out)."),
        ("measured_smoke.jsonl", smoke_events, "Compact stratified measured stream for ~1-minute smoke runs."),
        ("measured_full.jsonl", full_events, "Full measured stream across all 14 operation classes."),
        ("heldout_final.jsonl", heldout_events, "Independent v3_heldout stream reserved strictly for final reporting."),
    ]

    files_meta: Dict[str, Any] = {}
    for fname, events, desc in artifacts:
        fpath = out_dir / fname
        write_jsonl(fpath, events)
        summary = summarize_stream(events)
        files_meta[fname] = {
            "description": desc,
            "sha256": sha256_file(fpath),
            "size_bytes": fpath.stat().st_size,
            **summary,
        }

    manifest = {
        "schema_version": SCHEMA_VERSION,
        "generator_version": GENERATOR_VERSION,
        "seed": args.seed,
        "disjointness_policy": (
            "warmup.jsonl is built from testvectors/v1 and synthetic non-eval sequences; "
            "measured_smoke.jsonl and measured_full.jsonl are built from seed-v1, v2_realworld, and seeded cases; "
            "heldout_final.jsonl is built exclusively from v3_heldout and reserved for final reporting."
        ),
        "sources_and_licences": SOURCES_AND_LICENCES,
        "files": files_meta,
    }

    if args.manifest_out is not None:
        args.manifest_out.parent.mkdir(parents=True, exist_ok=True)
        args.manifest_out.write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8",
        )

    if args.sample_out is not None:
        write_jsonl(args.sample_out, extract_sample_events(full_events))

    if args.verify_manifest is not None:
        expected_manifest = json.loads(args.verify_manifest.read_text(encoding="utf-8"))
        for fname, info in expected_manifest["files"].items():
            actual_sha = files_meta[fname]["sha256"]
            if actual_sha != info["sha256"]:
                print(
                    f"ERROR: SHA-256 mismatch for {fname}: expected {info['sha256']}, got {actual_sha}",
                    file=sys.stderr,
                )
                return 1
        print(f"OK: all {len(files_meta)} workload files match {args.verify_manifest}")

    for fname, meta in files_meta.items():
        print(
            f"{fname:22s} total={meta['total_events']:5d} timed={meta['timed_events']:5d} "
            f"bytes={meta['size_bytes']:9d} sha256={meta['sha256'][:12]}"
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
