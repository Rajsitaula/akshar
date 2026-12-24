#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Integrity checker for the voice benchmark recording manifests.

Validates ``benchmarks/voice/manifests/akshar-realworld-v<semver>.jsonl`` and the
``MANIFEST.json`` next to it (pure Python 3 standard library):

  1. Schema ``akshar.voice.prompt/1``: required keys, types, allowed values.
  2. Unicode NFC, no stray characters, no em dash, tidy whitespace.
  3. Unique ids. No duplicate and no near-duplicate prompt text (compared after
     removing punctuation and spaces).
  4. No sentence shared between the ``dev``, ``validation`` and ``test`` splits.
  5. Every category present in every split.
  6. ``spoken`` present when ``text`` contains digits or an abbreviation dot, and
     free of digits and Latin letters.
  7. ``latin_tokens`` equal to the Latin-script tokens of ``text``. Every entry of
     ``proper_nouns`` occurs in ``text``.
  8. The owner's four manual test samples present verbatim (SHA-256 pinned below),
     each sentence of them present as its own prompt, all of them in ``dev``.
  9. ``MANIFEST.json``: version, licence, status, counts per category and per
     split, and the SHA-256 of the JSONL all match the data.

It checks form, not Nepali grammar. Whether a reference is correct Nepali is for
native linguists to decide (see ``benchmarks/voice/manifests/README.md``).

Usage::

    python3 benchmarks/voice/tools/check_manifest.py
    python3 benchmarks/voice/tools/check_manifest.py --json
    python3 benchmarks/voice/tools/check_manifest.py --update-manifest
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import unicodedata
from collections import Counter
from pathlib import Path
from typing import Any, Dict, List, Mapping, Optional, Sequence, Tuple

DEFAULT_MANIFEST_DIR = Path(__file__).resolve().parent.parent / "manifests"

PROMPT_SCHEMA = "akshar.voice.prompt/1"
SPLITS = ("dev", "validation", "test")
SOURCES = ("original", "owner_manual_test")
REQUIRED_STATUS = ("prompts_only_no_recordings_yet", "awaiting_native_linguist_review")
REQUIRED_KEYS = (
    "schema", "id", "split", "category", "text", "proper_nouns", "latin_tokens",
    "tags", "source", "notes",
)
OPTIONAL_KEYS = ("spoken",)
REQUIRED_MANIFEST_KEYS = (
    "schema_version", "dataset", "dataset_version", "date", "license", "status",
    "prompt_schema", "total_items", "files",
)

ID_RE = re.compile(r"^rw-\d{6}$")
TAG_RE = re.compile(r"^[a-z][a-z0-9_]*$")
CATEGORY_RE = re.compile(r"^[a-z][a-z0-9_]*$")
FILE_RE = re.compile(r"^akshar-realworld-v(\d+\.\d+\.\d+)\.jsonl$")
LATIN_TOKEN_RE = re.compile(r"[A-Za-z][A-Za-z0-9]*")
DIGIT_RE = re.compile(r"[0-9\u0966-\u096F]")
SENTENCE_END = "\u0964?!"
ZWJ = "\u200d"
ZWNJ = "\u200c"
EM_DASH = "\u2014"

# Characters a prompt may contain besides Devanagari and ASCII letters and digits.
ALLOWED_PUNCT = set(" ,;:.?!\"'()/-%\u0964\u2013\u2018\u2019\u201c\u201d\u2026" + ZWJ + ZWNJ)

# Verbs whose past forms need the eyelash form of ra (ra + virama + ZWJ + ya).
EYELASH_STEMS = ("गर", "पर", "सर", "मर", "हेर", "झर", "भर", "फेर", "घेर", "हार", "मार", "सार")
EYELASH_MISSING_RE = re.compile(
    "(?:^|(?<=\\s))न?(?:" + "|".join(EYELASH_STEMS) + ")\u094d\u092f[\u094b\u094c]"
)

# SHA-256 of the NFC UTF-8 text of the owner's four manual test samples
# (SPEC-BENCH section 4). The text itself lives in the manifest.
OWNER_SAMPLE_SHA256: Mapping[str, str] = {
    "owner_sample_1": "c9cb912e37714adffd29220f2bc50375bc98090abde64272dcd570e89609d1cd",
    "owner_sample_2": "16dd25d76e0bcc576fb9688e9e496583f1b7cd5117ba692a7101af1b6b5dd447",
    "owner_sample_3": "fb38c4006d02496821d8b914a0d5130ad5c47b3b945627b6e3a54f6762b6cecc",
    "owner_sample_4": "43fb660d651e23d46d52a3d723df27d04ce70a4fdddb648943d76e16a16a5c34",
}

COMMAND_MAX_WORDS = 4
PARAGRAPH_MIN_WORDS = 40
PARAGRAPH_MAX_WORDS = 120
NEAR_DUPLICATE_MIN_CHARS = 12
NEAR_DUPLICATE_SIMILARITY = 0.85


def sha256_file(path: Path) -> str:
    """Compute lowercase hexadecimal SHA-256 digest of ``path``."""
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def sha256_text(text: str) -> str:
    """SHA-256 of the NFC form of ``text`` encoded as UTF-8."""
    return hashlib.sha256(unicodedata.normalize("NFC", text).encode("utf-8")).hexdigest()


def is_nfc(text: str) -> bool:
    """Return True iff ``text`` is already in Unicode Normalization Form C."""
    return unicodedata.normalize("NFC", text) == text


def compare_key(text: str) -> str:
    """Key for duplicate checks: NFC, case-folded, punctuation and spaces removed."""
    out = []
    for ch in unicodedata.normalize("NFC", text).casefold():
        if ch in (ZWJ, ZWNJ) or ch.isspace():
            continue
        if unicodedata.category(ch)[0] in ("P", "S", "Z", "C"):
            continue
        out.append(ch)
    return "".join(out)


def split_sentences(text: str) -> List[str]:
    """Split ``text`` at danda, question mark and exclamation mark."""
    parts = re.split("[" + re.escape(SENTENCE_END) + "]", text)
    return [p.strip() for p in parts if p.strip()]


def word_count(text: str) -> int:
    return len(text.split())


def levenshtein(a: str, b: str, limit: Optional[int] = None) -> int:
    """Edit distance between ``a`` and ``b``. Stops early above ``limit``."""
    if a == b:
        return 0
    if len(a) < len(b):
        a, b = b, a
    previous = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        current = [i]
        best = i
        for j, cb in enumerate(b, 1):
            cost = min(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + (ca != cb))
            current.append(cost)
            if cost < best:
                best = cost
        if limit is not None and best > limit:
            return limit + 1
        previous = current
    return previous[-1]


def similarity(a: str, b: str) -> float:
    """1 minus the edit distance divided by the longer length (1.0 means equal)."""
    longest = max(len(a), len(b))
    if longest == 0:
        return 1.0
    limit = int(longest * (1.0 - NEAR_DUPLICATE_SIMILARITY)) + 1
    return 1.0 - levenshtein(a, b, limit) / longest


def _bigrams(key: str) -> Counter:
    return Counter(key[i:i + 2] for i in range(len(key) - 1))


def find_near_duplicates(keys: Sequence[Tuple[str, str]]) -> List[Tuple[str, str, float]]:
    """Return ``(id_a, id_b, similarity)`` for every near-duplicate pair.

    ``keys`` holds ``(id, compare_key)``. Two prompts are near-duplicates when both
    keys have at least ``NEAR_DUPLICATE_MIN_CHARS`` characters and their similarity
    is at least ``NEAR_DUPLICATE_SIMILARITY``. Identical keys are reported by the
    exact-duplicate check instead.
    """
    long_keys = [(i, k, _bigrams(k)) for i, k in keys if len(k) >= NEAR_DUPLICATE_MIN_CHARS]
    long_keys.sort(key=lambda item: len(item[1]))
    found: List[Tuple[str, str, float]] = []
    for x, (id_a, key_a, grams_a) in enumerate(long_keys):
        size_a = sum(grams_a.values())
        for id_b, key_b, grams_b in long_keys[x + 1:]:
            if len(key_a) < NEAR_DUPLICATE_SIMILARITY * len(key_b):
                break  # sorted by length: every later key is longer still
            if key_a == key_b:
                continue
            shared = sum((grams_a & grams_b).values())
            if 2.0 * shared < 0.6 * (size_a + sum(grams_b.values())):
                continue
            score = similarity(key_a, key_b)
            if score >= NEAR_DUPLICATE_SIMILARITY:
                found.append((id_a, id_b, round(score, 3)))
    return found


def load_jsonl(path: Path, errors: List[str]) -> List[Dict[str, Any]]:
    """Read one JSON object per line. Malformed lines are reported in ``errors``."""
    records: List[Dict[str, Any]] = []
    with path.open("r", encoding="utf-8") as handle:
        for line_no, line in enumerate(handle, 1):
            if not line.strip():
                errors.append(f"{path.name}:{line_no}: blank line")
                continue
            try:
                record = json.loads(line)
            except json.JSONDecodeError as exc:
                errors.append(f"{path.name}:{line_no}: invalid JSON: {exc}")
                continue
            if not isinstance(record, dict):
                errors.append(f"{path.name}:{line_no}: line is not a JSON object")
                continue
            record["_line"] = line_no
            records.append(record)
    return records


def _check_text_field(errors: List[str], where: str, field: str, value: str) -> None:
    if not is_nfc(value):
        errors.append(f"{where}: field '{field}' is not Unicode NFC")
    if value != value.strip():
        errors.append(f"{where}: field '{field}' has leading or trailing whitespace")
    if "  " in value or "\t" in value or "\n" in value or "\r" in value:
        errors.append(f"{where}: field '{field}' has a tab, line break or double space")
    if EM_DASH in value:
        errors.append(f"{where}: field '{field}' contains an em dash (U+2014)")


def _check_prompt_characters(errors: List[str], where: str, field: str, value: str) -> None:
    for ch in value:
        code = ord(ch)
        if 0x0900 <= code <= 0x097F:
            continue
        if ch.isascii() and ch.isalnum():
            continue
        if ch in ALLOWED_PUNCT:
            continue
        errors.append(f"{where}: field '{field}' contains unexpected character U+{code:04X}")
        break
    if re.search(r"\s[,;:.?!\u0964]", value):
        errors.append(f"{where}: field '{field}' has a space before a punctuation mark")
    if EYELASH_MISSING_RE.search(value):
        errors.append(
            f"{where}: field '{field}' writes a verb form with reph where the eyelash "
            "form (ra, virama, ZWJ, ya) is expected"
        )


def _check_string_list(errors: List[str], where: str, field: str, value: Any) -> bool:
    if not isinstance(value, list):
        errors.append(f"{where}: field '{field}' must be a list")
        return False
    ok = True
    for idx, item in enumerate(value):
        if not isinstance(item, str) or not item:
            errors.append(f"{where}: field '{field}[{idx}]' must be a non-empty string")
            ok = False
            continue
        _check_text_field(errors, where, f"{field}[{idx}]", item)
    if ok and len(set(value)) != len(value):
        errors.append(f"{where}: field '{field}' has repeated entries")
    return ok


def validate_record(record: Mapping[str, Any], name: str, errors: List[str]) -> None:
    """Validate one prompt against schema ``akshar.voice.prompt/1``."""
    where = f"{name}:{record.get('_line', '?')}"
    for key in REQUIRED_KEYS:
        if key not in record:
            errors.append(f"{where}: missing required key '{key}'")
    for key in record:
        if key not in REQUIRED_KEYS and key not in OPTIONAL_KEYS and key != "_line":
            errors.append(f"{where}: unknown key '{key}'")
    if record.get("schema") != PROMPT_SCHEMA:
        errors.append(f"{where}: 'schema' must be '{PROMPT_SCHEMA}'")
    rid = record.get("id")
    if not isinstance(rid, str) or not ID_RE.match(rid):
        errors.append(f"{where}: 'id' must look like rw-000123")
    if record.get("split") not in SPLITS:
        errors.append(f"{where}: 'split' must be one of {', '.join(SPLITS)}")
    category = record.get("category")
    if not isinstance(category, str) or not CATEGORY_RE.match(category):
        errors.append(f"{where}: 'category' must be a lower-case identifier")
    if record.get("source") not in SOURCES:
        errors.append(f"{where}: 'source' must be one of {', '.join(SOURCES)}")
    notes = record.get("notes")
    if not isinstance(notes, str):
        errors.append(f"{where}: 'notes' must be a string (it may be empty)")
    else:
        if notes:
            _check_text_field(errors, where, "notes", notes)

    text = record.get("text")
    if not isinstance(text, str) or not text.strip():
        errors.append(f"{where}: 'text' must be a non-empty string")
        return
    _check_text_field(errors, where, "text", text)
    _check_prompt_characters(errors, where, "text", text)
    if text[-1] not in SENTENCE_END:
        errors.append(f"{where}: 'text' must end with a danda, question mark or exclamation mark")

    spoken = record.get("spoken")
    needs_spoken = bool(DIGIT_RE.search(text)) or "." in text
    if "spoken" in record:
        if not isinstance(spoken, str) or not spoken.strip():
            errors.append(f"{where}: 'spoken' must be a non-empty string when present")
        else:
            _check_text_field(errors, where, "spoken", spoken)
            _check_prompt_characters(errors, where, "spoken", spoken)
            if spoken == text:
                errors.append(f"{where}: 'spoken' must be left out when it equals 'text'")
            if DIGIT_RE.search(spoken):
                errors.append(f"{where}: 'spoken' must spell numbers out, it contains digits")
            if LATIN_TOKEN_RE.search(spoken):
                errors.append(f"{where}: 'spoken' must be written in Devanagari only")
            if "." in spoken:
                errors.append(f"{where}: 'spoken' must expand abbreviations, it contains a dot")
    elif needs_spoken:
        errors.append(
            f"{where}: 'spoken' is required because 'text' contains digits or an abbreviation dot"
        )

    if _check_string_list(errors, where, "latin_tokens", record.get("latin_tokens")):
        expected: List[str] = []
        for match in LATIN_TOKEN_RE.finditer(text):
            if match.group(0) not in expected:
                expected.append(match.group(0))
        if record["latin_tokens"] != expected:
            errors.append(
                f"{where}: 'latin_tokens' {record['latin_tokens']} does not match the "
                f"Latin tokens of 'text' {expected}"
            )
        if expected and "spoken" not in record:
            errors.append(
                f"{where}: 'spoken' is required because 'text' contains Latin-script tokens"
            )
    if _check_string_list(errors, where, "proper_nouns", record.get("proper_nouns")):
        for noun in record["proper_nouns"]:
            if noun not in text:
                errors.append(f"{where}: proper noun '{noun}' does not occur in 'text'")
    if _check_string_list(errors, where, "tags", record.get("tags")):
        for tag in record["tags"]:
            if not TAG_RE.match(tag):
                errors.append(f"{where}: tag '{tag}' must be a lower-case identifier")

    words = word_count(text)
    if category == "command" and words > COMMAND_MAX_WORDS:
        errors.append(f"{where}: a 'command' prompt has {words} words, at most {COMMAND_MAX_WORDS}")
    if category == "paragraph" and record.get("source") == "original":
        if not PARAGRAPH_MIN_WORDS <= words <= PARAGRAPH_MAX_WORDS:
            errors.append(
                f"{where}: a 'paragraph' prompt has {words} words, expected "
                f"{PARAGRAPH_MIN_WORDS} to {PARAGRAPH_MAX_WORDS}"
            )
    if record.get("source") == "owner_manual_test" and record.get("split") != "dev":
        errors.append(f"{where}: an owner manual test prompt must be in the 'dev' split")

    if isinstance(notes, str):
        haystack = text + " " + (spoken if isinstance(spoken, str) else "")
        for entry in notes.split(";"):
            entry = entry.strip()
            if not entry.startswith("variant:"):
                continue
            preferred, sep, alternatives = entry[len("variant:"):].partition("=")
            if not sep or not preferred or not alternatives or "" in alternatives.split("|"):
                errors.append(f"{where}: malformed note '{entry}', expected variant:A=B|C")
            elif preferred not in haystack:
                errors.append(f"{where}: note '{entry}' names a form that is not in the prompt")


def check_owner_samples(
    records: Sequence[Mapping[str, Any]],
    name: str,
    owner_hashes: Mapping[str, str],
    errors: List[str],
) -> None:
    """The owner's samples must be present verbatim, whole and by sentence, in dev."""
    owner = [r for r in records if r.get("source") == "owner_manual_test"]
    owner_texts = {r.get("text") for r in owner if isinstance(r.get("text"), str)}
    for tag, digest in owner_hashes.items():
        whole = [
            r for r in owner
            if isinstance(r.get("tags"), list) and tag in r["tags"] and "owner_paragraph" in r["tags"]
        ]
        if len(whole) != 1:
            errors.append(
                f"{name}: expected exactly one prompt tagged '{tag}' and 'owner_paragraph' "
                f"with source 'owner_manual_test', found {len(whole)}"
            )
            continue
        record = whole[0]
        text = record.get("text") if isinstance(record.get("text"), str) else ""
        if sha256_text(text) != digest:
            errors.append(
                f"{name}:{record.get('_line', '?')}: text of '{tag}' differs from the "
                "owner's sample (SHA-256 mismatch)"
            )
        if record.get("split") != "dev":
            errors.append(f"{name}:{record.get('_line', '?')}: '{tag}' must be in the 'dev' split")
        ends = [m.end() for m in re.finditer("[" + re.escape(SENTENCE_END) + "]", text)]
        start = 0
        for end in ends:
            sentence = text[start:end].strip()
            start = end
            if sentence and sentence not in owner_texts:
                errors.append(
                    f"{name}: a sentence of '{tag}' is missing as its own prompt: "
                    f"{sentence[:40]}..."
                )


def summarise(records: Sequence[Mapping[str, Any]]) -> Dict[str, Any]:
    """Counts that MANIFEST.json must repeat exactly."""
    categories: Dict[str, int] = {}
    by_category: Dict[str, Dict[str, int]] = {}
    splits = {split: 0 for split in SPLITS}
    for record in records:
        category = record.get("category")
        split = record.get("split")
        if not isinstance(category, str) or split not in SPLITS:
            continue
        categories[category] = categories.get(category, 0) + 1
        by_category.setdefault(category, {s: 0 for s in SPLITS})[split] += 1
        splits[split] += 1

    def tagged(tag: str) -> int:
        return sum(1 for r in records if isinstance(r.get("tags"), list) and tag in r["tags"])

    return {
        "item_count": len(records),
        "word_count": sum(word_count(r["text"]) for r in records if isinstance(r.get("text"), str)),
        "category_counts": categories,
        "split_counts": splits,
        "category_split_counts": by_category,
        "condition_matrix_count": tagged("condition_matrix"),
        "owner_manual_test_count": sum(1 for r in records if r.get("source") == "owner_manual_test"),
    }


def check_manifest_json(
    manifest: Mapping[str, Any],
    manifest_dir: Path,
    data: Mapping[str, Tuple[List[Dict[str, Any]], Dict[str, Any]]],
    errors: List[str],
) -> None:
    """Compare MANIFEST.json with the JSONL files it describes."""
    for key in REQUIRED_MANIFEST_KEYS:
        if key not in manifest:
            errors.append(f"MANIFEST.json: missing required key '{key}'")
    if manifest.get("prompt_schema") not in (None, PROMPT_SCHEMA):
        errors.append(f"MANIFEST.json: 'prompt_schema' must be '{PROMPT_SCHEMA}'")
    if "license" in manifest and manifest["license"] != "CC0-1.0":
        errors.append("MANIFEST.json: 'license' must be 'CC0-1.0'")
    date = manifest.get("date")
    if date is not None and not (isinstance(date, str) and re.match(r"^\d{4}-\d{2}-\d{2}$", date)):
        errors.append("MANIFEST.json: 'date' must be written YYYY-MM-DD")
    status = manifest.get("status")
    if status is not None:
        listed = status if isinstance(status, list) else [status]
        for needed in REQUIRED_STATUS:
            if needed not in listed:
                errors.append(f"MANIFEST.json: 'status' must include '{needed}'")
    files = manifest.get("files")
    if not isinstance(files, list) or not files:
        errors.append("MANIFEST.json: 'files' must be a non-empty list")
        return
    total = 0
    described = set()
    for entry in files:
        if not isinstance(entry, dict) or not isinstance(entry.get("path"), str):
            errors.append("MANIFEST.json: every entry of 'files' needs a 'path'")
            continue
        path = entry["path"]
        described.add(path)
        match = FILE_RE.match(path)
        if not match:
            errors.append(f"MANIFEST.json: '{path}' is not named akshar-realworld-v<semver>.jsonl")
        elif len(files) == 1 and manifest.get("dataset_version") != match.group(1):
            errors.append(
                f"MANIFEST.json: 'dataset_version' {manifest.get('dataset_version')!r} does not "
                f"match the file name version {match.group(1)!r}"
            )
        if path not in data:
            errors.append(f"MANIFEST.json: file '{path}' is listed but missing on disk")
            continue
        _records, summary = data[path]
        total += summary["item_count"]
        actual_hash = sha256_file(manifest_dir / path)
        if entry.get("sha256") != actual_hash:
            errors.append(
                f"MANIFEST.json: SHA-256 mismatch for '{path}' "
                f"(manifest {entry.get('sha256')!r}, actual {actual_hash!r})"
            )
        for key in (
            "item_count", "word_count", "category_counts", "split_counts",
            "category_split_counts", "condition_matrix_count", "owner_manual_test_count",
        ):
            if entry.get(key) != summary[key]:
                errors.append(
                    f"MANIFEST.json: '{key}' for '{path}' does not match the data "
                    f"(manifest {entry.get(key)!r}, actual {summary[key]!r})"
                )
    for path in data:
        if path not in described:
            errors.append(f"MANIFEST.json: file '{path}' exists but is not listed in 'files'")
    if isinstance(manifest.get("total_items"), int) and manifest["total_items"] != total:
        errors.append(
            f"MANIFEST.json: 'total_items' is {manifest['total_items']}, the files hold {total}"
        )
    renderings = manifest.get("latin_token_renderings")
    if isinstance(renderings, dict):
        for path, (records, _summary) in data.items():
            for record in records:
                for token in record.get("latin_tokens") or []:
                    if isinstance(token, str) and token.lower() not in renderings:
                        errors.append(
                            f"MANIFEST.json: 'latin_token_renderings' has no entry for "
                            f"'{token.lower()}' (used in {path}:{record.get('_line', '?')})"
                        )


def validate_file(
    path: Path,
    owner_hashes: Mapping[str, str],
    errors: List[str],
) -> Tuple[List[Dict[str, Any]], Dict[str, Any]]:
    """Run every per-file check on one manifest JSONL."""
    name = path.name
    records = load_jsonl(path, errors)
    for record in records:
        validate_record(record, name, errors)

    seen_ids: Dict[str, int] = {}
    for record in records:
        rid = record.get("id")
        if isinstance(rid, str):
            if rid in seen_ids:
                errors.append(
                    f"{name}:{record['_line']}: duplicate id '{rid}' "
                    f"(first seen on line {seen_ids[rid]})"
                )
            else:
                seen_ids[rid] = record["_line"]

    usable = [r for r in records if isinstance(r.get("text"), str) and r["text"].strip()]
    seen_keys: Dict[str, Mapping[str, Any]] = {}
    for record in usable:
        key = compare_key(record["text"])
        if key in seen_keys:
            errors.append(
                f"{name}:{record['_line']}: duplicate text, same as line "
                f"{seen_keys[key]['_line']} after removing punctuation and spaces"
            )
        else:
            seen_keys[key] = record
    lines = {str(r.get("id")): r["_line"] for r in usable}
    pairs = find_near_duplicates([(str(r.get("id")), compare_key(r["text"])) for r in usable])
    for id_a, id_b, score in pairs:
        errors.append(
            f"{name}:{lines[id_b]}: near-duplicate of line {lines[id_a]} "
            f"('{id_a}' and '{id_b}', similarity {score})"
        )

    sentence_home: Dict[str, Tuple[str, int]] = {}
    for record in usable:
        split = record.get("split")
        if split not in SPLITS:
            continue
        for sentence in split_sentences(record["text"]):
            key = compare_key(sentence)
            if not key:
                continue
            if key in sentence_home and sentence_home[key][0] != split:
                errors.append(
                    f"{name}:{record['_line']}: sentence '{sentence[:40]}' is in split "
                    f"'{split}' and also in split '{sentence_home[key][0]}' "
                    f"(line {sentence_home[key][1]})"
                )
            else:
                sentence_home.setdefault(key, (split, record["_line"]))

    summary = summarise(records)
    for category, counts in sorted(summary["category_split_counts"].items()):
        for split in SPLITS:
            if counts[split] == 0:
                errors.append(f"{name}: category '{category}' has no prompt in split '{split}'")
    for split in SPLITS:
        if not any(
            r.get("split") == split and isinstance(r.get("tags"), list)
            and "condition_matrix" in r["tags"] for r in records
        ):
            errors.append(f"{name}: split '{split}' has no prompt tagged 'condition_matrix'")

    check_owner_samples(records, name, owner_hashes, errors)
    return records, summary


def run_checks(
    manifest_dir: Path = DEFAULT_MANIFEST_DIR,
    owner_hashes: Mapping[str, str] = OWNER_SAMPLE_SHA256,
) -> Dict[str, Any]:
    """Validate every manifest in ``manifest_dir`` and return a result dictionary."""
    errors: List[str] = []
    manifest_dir = Path(manifest_dir)
    data: Dict[str, Tuple[List[Dict[str, Any]], Dict[str, Any]]] = {}
    paths = sorted(manifest_dir.glob("akshar-realworld-v*.jsonl"))
    if not paths:
        errors.append(f"no akshar-realworld-v*.jsonl file found in {manifest_dir}")
    for path in paths:
        data[path.name] = validate_file(path, owner_hashes, errors)

    manifest_path = manifest_dir / "MANIFEST.json"
    manifest: Dict[str, Any] = {}
    if not manifest_path.is_file():
        errors.append(f"MANIFEST.json not found in {manifest_dir}")
    else:
        try:
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        except json.JSONDecodeError as exc:
            errors.append(f"MANIFEST.json: invalid JSON: {exc}")
        else:
            if EM_DASH in manifest_path.read_text(encoding="utf-8"):
                errors.append("MANIFEST.json: contains an em dash (U+2014)")
            check_manifest_json(manifest, manifest_dir, data, errors)

    return {
        "ok": not errors,
        "manifest_dir": str(manifest_dir),
        "dataset_version": manifest.get("dataset_version"),
        "status": manifest.get("status"),
        "files": {
            name: {
                "sha256": sha256_file(manifest_dir / name),
                **{k: v for k, v in summary.items()},
            }
            for name, (_records, summary) in data.items()
        },
        "error_count": len(errors),
        "errors": errors,
    }


def update_manifest(manifest_dir: Path = DEFAULT_MANIFEST_DIR) -> List[str]:
    """Rewrite the counts and SHA-256 digests in MANIFEST.json from the data.

    Use it after a reviewed edit of the prompts. It does not touch version, date
    or status: bump those by hand, and never change a released version in place.
    """
    manifest_dir = Path(manifest_dir)
    manifest_path = manifest_dir / "MANIFEST.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    changed: List[str] = []
    total = 0
    for entry in manifest.get("files", []):
        path = manifest_dir / entry["path"]
        scratch: List[str] = []
        summary = summarise(load_jsonl(path, scratch))
        fresh = {"sha256": sha256_file(path), **summary}
        for key, value in fresh.items():
            if entry.get(key) != value:
                entry[key] = value
                changed.append(f"{entry['path']}: {key}")
        total += summary["item_count"]
    if manifest.get("total_items") != total:
        manifest["total_items"] = total
        changed.append("total_items")
    if changed:
        manifest_path.write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )
    return changed


def _format_text_report(result: Mapping[str, Any]) -> str:
    lines = [
        "Voice manifest check",
        f"  directory: {result['manifest_dir']}",
        f"  version:   {result['dataset_version']}",
        f"  status:    {result['status']}",
    ]
    for name, info in result["files"].items():
        lines.append(f"  file:      {name}")
        lines.append(f"    sha256:  {info['sha256']}")
        lines.append(
            f"    prompts: {info['item_count']}  words: {info['word_count']}  "
            f"condition_matrix: {info['condition_matrix_count']}  "
            f"owner_manual_test: {info['owner_manual_test_count']}"
        )
        split_counts = info["split_counts"]
        lines.append(
            "    splits:  " + "  ".join(f"{split} {split_counts[split]}" for split in SPLITS)
        )
        lines.append(f"    {'category':<22}{'total':>6}{'dev':>6}{'val':>6}{'test':>6}")
        for category, total in info["category_counts"].items():
            row = info["category_split_counts"][category]
            lines.append(
                f"    {category:<22}{total:>6}{row['dev']:>6}{row['validation']:>6}{row['test']:>6}"
            )
    if result["ok"]:
        lines.append("RESULT: PASS (0 errors)")
    else:
        lines.append(f"RESULT: FAIL ({result['error_count']} errors)")
        lines.extend(f"  - {error}" for error in result["errors"])
    return "\n".join(lines)


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Validate the voice benchmark recording manifests and MANIFEST.json."
    )
    parser.add_argument(
        "--manifest-dir", type=Path, default=DEFAULT_MANIFEST_DIR,
        help="directory holding akshar-realworld-v*.jsonl and MANIFEST.json",
    )
    parser.add_argument("--json", action="store_true", help="print the result as JSON")
    parser.add_argument(
        "--update-manifest", action="store_true",
        help="rewrite counts and SHA-256 in MANIFEST.json from the data, then validate",
    )
    args = parser.parse_args(argv)
    if args.update_manifest:
        for item in update_manifest(args.manifest_dir):
            print(f"updated {item}", file=sys.stderr)
    result = run_checks(args.manifest_dir)
    if args.json:
        print(json.dumps(result, indent=2, ensure_ascii=False))
    else:
        print(_format_text_report(result))
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
