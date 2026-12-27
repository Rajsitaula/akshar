#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Record schema of the Roman-Nepali parallel dataset.

Mirrors ``website/db/migrations/012_roman_nepali_translit_dataset.sql`` and section 13 of the
dataset brief. Unicode hygiene and PII patterns are reused from ``tools/corpus/akshar_corpus.py``.

The one rule this module enforces everywhere: a program may never assign a human status.
"""

from __future__ import annotations

import dataclasses
import datetime
import hashlib
import importlib.util
import json
import os
import re
import sys
import uuid
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional

TOOL_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOL_DIR.parents[1]
DEFAULT_AKSHAR_DATA = REPO_ROOT.parent / "akshar-data"


def akshar_data_dir() -> Path:
    return Path(os.environ.get("AKSHAR_DATA") or DEFAULT_AKSHAR_DATA)


def _load_corpus_module():
    name = "akshar_corpus"
    if name in sys.modules:
        return sys.modules[name]
    spec = importlib.util.spec_from_file_location(name, REPO_ROOT / "tools" / "corpus" / "akshar_corpus.py")
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


corpus = _load_corpus_module()

SCHEMA_VERSION = "1.0"
PIPELINE_VERSION = "akshar-translit-pipeline-1.0"

# --- Enumerations (identical to the CHECK constraints of migration 012) ------------------------

VERIFICATION_STATUSES = (
    "SYNTHETIC_RAW",
    "SYNTHETIC_VALIDATED",
    "SYNTHETIC_HIGH_CONFIDENCE",
    "PENDING_HUMAN_VERIFICATION",
    "HUMAN_CORRECTED",
    "HUMAN_VERIFIED",
    "MULTIPLE_VALID_TARGETS",
    "QUARANTINED",
    "REJECTED",
    "TRAINING_APPROVED",
    "EVALUATION_RESERVED",
)
# The only statuses this pipeline may write. The others need people or a moderator.
AUTOMATED_STATUSES = frozenset(
    {
        "SYNTHETIC_RAW",
        "SYNTHETIC_VALIDATED",
        "SYNTHETIC_HIGH_CONFIDENCE",
        "PENDING_HUMAN_VERIFICATION",
        "QUARANTINED",
        "REJECTED",
    }
)
HUMAN_STATUSES = frozenset(VERIFICATION_STATUSES) - AUTOMATED_STATUSES
USABLE_STATUSES = ("SYNTHETIC_VALIDATED", "SYNTHETIC_HIGH_CONFIDENCE", "PENDING_HUMAN_VERIFICATION")

CATEGORIES = (
    "everyday_conversation",
    "family_relationships",
    "social_media",
    "messenger_chat",
    "education_exams",
    "business_office",
    "shopping_finance",
    "technology_programming",
    "agriculture_rural",
    "health_fitness",
    "travel_transport",
    "nepali_literature",
    "news_journalism",
    "government_admin",
    "festivals_culture",
    "regional_expressions",
    "colloquial_nepali",
    "formal_informal",
    "questions_commands",
    "humour_idioms",
    "numbers_dates_units",
    "names_places",
    "mixed_nepali_english",
)
REGISTERS = ("conversational", "informal", "formal", "literary", "news", "technical", "educational")
LENGTH_BUCKETS = ("short", "medium", "paragraph")
DIFFICULTIES = ("easy", "medium", "hard", "ambiguous")
SPLITS = ("train", "validation", "evaluation")
DATASET_SPLITS = ("unassigned",) + SPLITS
EXPORT_BUCKETS = (
    "synthetic_train",
    "synthetic_validated",
    "human_verified",
    "human_corrected",
    "validation",
    "evaluation",
)
PHASES = {
    "phase1_10k": 10_000,
    "phase2_100k": 100_000,
    "phase3_500k": 500_000,
    "phase4_1m": 1_000_000,
    "phase5_5m": 5_000_000,
}
MAX_TEXT_CHARS = 2000

# --- Text normalization ------------------------------------------------------------------------

_DIGIT_COLON_RE = re.compile(r"(?<=[0-9\u0966-\u096f]):(?=[0-9\u0966-\u096f])")
_COLON_HOLD = "\ue000"
_SPACE_RE = re.compile(r"\s+")
_EDGE_PUNCT_RE = re.compile(r"[^\w\u0900-\u0963\u0966-\u097f\u200c\u200d]+", re.UNICODE)
# ZWJ/ZWNJ only choose a glyph shape; two spellings that differ in them are one sentence.
_JOINERS = str.maketrans("", "", "\u200c\u200d")


def normalize_unicode(text: str) -> str:
    """NFC and Devanagari hygiene of the corpus pipeline.

    The corpus rule reads every colon between two Devanagari characters as a visarga, which would
    turn the time ``७:३०`` into ``७ः३०``: a colon between digits is held back.
    """
    held = _DIGIT_COLON_RE.sub(_COLON_HOLD, text or "")
    return corpus.normalize_text(held).replace(_COLON_HOLD, ":")


def normalize_roman(text: str) -> str:
    """``roman_normalized`` exactly as migration 012 computes it for its seed rows."""
    return _SPACE_RE.sub(" ", (text or "").strip()).lower()


def roman_dedup_key(text: str) -> str:
    """Case, punctuation and spacing do not make a new sentence."""
    return _SPACE_RE.sub(" ", _EDGE_PUNCT_RE.sub(" ", normalize_roman(text))).strip()


def unicode_dedup_key(text: str) -> str:
    folded = normalize_unicode(text).translate(_JOINERS).lower()
    return _SPACE_RE.sub(" ", _EDGE_PUNCT_RE.sub(" ", folded)).strip()


def sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def stable_hash64(text: str) -> int:
    return int.from_bytes(hashlib.blake2b(text.encode("utf-8"), digest_size=8).digest(), "big")


def utc_now_iso() -> str:
    return datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


_NAMESPACE = uuid.UUID("6f0a4a53-2c5b-5b0e-9a55-0d2f6c1e7a10")


def stable_uuid(*parts: str) -> str:
    return str(uuid.uuid5(_NAMESPACE, "\x1f".join(parts)))


_SENTENCE_END_RE = re.compile(r"[।?!]+(?:\s|$)|(?<=[a-z])\.(?:\s|$)")


def length_bucket(unicode_text: str) -> str:
    words = len(unicode_text.split())
    sentences = len(_SENTENCE_END_RE.findall(unicode_text))
    if words >= 30 or (sentences >= 3 and words >= 12):
        return "paragraph"
    return "short" if words <= 5 else "medium"


# --- Records -----------------------------------------------------------------------------------


@dataclass
class LanguageSpan:
    """A stretch that stays in Latin script. ``lang`` is ``en``, or ``und`` for URLs and the like."""

    text: str
    lang: str = "en"
    preserveLatin: bool = True

    def to_dict(self) -> Dict[str, Any]:
        return {"text": self.text, "lang": self.lang, "preserveLatin": self.preserveLatin}


@dataclass
class RomanVariant:
    """Another way to type the same sentence.

    ``isIntentionalTypo`` separates a simulated slip of the finger (``True``) from a spelling people
    choose on purpose (``False``). It is never guessed: the producer has to state it.
    """

    roman: str
    variantType: str
    isIntentionalTypo: bool
    source: str = "synthetic"

    def __post_init__(self) -> None:
        if not isinstance(self.isIntentionalTypo, bool):
            raise ValueError("isIntentionalTypo must be stated as true or false")

    def to_dict(self) -> Dict[str, Any]:
        return dataclasses.asdict(self)


class SchemaError(ValueError):
    pass


@dataclass
class SentenceRecord:
    roman_text: str
    unicode_text: str
    category: str
    generation_method: str
    generation_model: str = ""
    register: str = "conversational"
    sentence_id: str = ""
    sentence_group_id: str = ""
    original_roman_text: str = ""
    original_unicode_text: str = ""
    alternative_unicode_targets: List[str] = field(default_factory=list)
    alternative_roman_variants: List[RomanVariant] = field(default_factory=list)
    corrected_grammar_text: Optional[str] = None
    language_spans: List[LanguageSpan] = field(default_factory=list)
    length_bucket: str = ""
    difficulty: str = "medium"
    has_code_mix: bool = False
    has_intentional_typo: bool = False
    is_ambiguous: bool = False
    vocabulary_coverage: List[str] = field(default_factory=list)
    roman_variant_tags: List[str] = field(default_factory=list)
    validation_method: str = ""
    validation_model: str = ""
    akshar_engine_output: Optional[str] = None
    akshar_engine_version: Optional[str] = None
    akshar_disagrees: bool = False
    akshar_cer: Optional[float] = None
    confidence_score: float = 0.5
    validator_agreement: Optional[float] = None
    quality_flags: List[str] = field(default_factory=list)
    moderation_flags: List[str] = field(default_factory=list)
    moderation_flagged: bool = False
    verification_status: str = "SYNTHETIC_RAW"
    priority_score: float = 0.5
    is_audit_sample: bool = False
    required_reviews: int = 2
    human_review_count: int = 0
    correction_history: List[Dict[str, Any]] = field(default_factory=list)
    provenance: Dict[str, Any] = field(default_factory=dict)
    license: str = "CC0-1.0"
    dataset_split: str = "unassigned"
    created_at: str = ""
    updated_at: str = ""

    def __post_init__(self) -> None:
        self.alternative_roman_variants = [
            v if isinstance(v, RomanVariant) else RomanVariant(**v) for v in self.alternative_roman_variants
        ]
        self.language_spans = [
            s if isinstance(s, LanguageSpan) else LanguageSpan(**s) for s in self.language_spans
        ]
        # The generated text is kept as it came, before any normalization.
        self.original_roman_text = self.original_roman_text or self.roman_text
        self.original_unicode_text = self.original_unicode_text or self.unicode_text
        self.unicode_text = normalize_unicode(self.unicode_text)
        self.roman_text = _SPACE_RE.sub(" ", self.roman_text or "").strip()
        self.length_bucket = self.length_bucket or length_bucket(self.unicode_text)
        self.sentence_id = self.sentence_id or stable_uuid("sentence", self.roman_sha256, self.unicode_sha256)
        self.sentence_group_id = self.sentence_group_id or stable_uuid("group", self.unicode_sha256)
        self.created_at = self.created_at or utc_now_iso()
        self.updated_at = self.updated_at or self.created_at

    @property
    def roman_normalized(self) -> str:
        return normalize_roman(self.roman_text)

    @property
    def unicode_normalized(self) -> str:
        return self.unicode_text

    @property
    def roman_sha256(self) -> str:
        return sha256_text(self.roman_normalized)

    @property
    def unicode_sha256(self) -> str:
        return sha256_text(self.unicode_normalized)

    def set_automated_status(self, status: str) -> None:
        if status not in AUTOMATED_STATUSES:
            raise SchemaError(f"the pipeline may not assign {status}")
        self.verification_status = status

    def check(self) -> List[str]:
        """Every violation of the database constraints, so that a bad row never reaches an import."""
        problems: List[str] = []

        def one_of(name: str, allowed: Iterable[str]) -> None:
            if getattr(self, name) not in allowed:
                problems.append(f"{name}={getattr(self, name)!r} is not allowed")

        one_of("category", CATEGORIES)
        one_of("register", REGISTERS)
        one_of("length_bucket", LENGTH_BUCKETS)
        one_of("difficulty", DIFFICULTIES)
        one_of("verification_status", VERIFICATION_STATUSES)
        one_of("dataset_split", DATASET_SPLITS)
        for name in ("roman_text", "unicode_text"):
            if not 1 <= len(getattr(self, name)) <= MAX_TEXT_CHARS:
                problems.append(f"{name} must have 1..{MAX_TEXT_CHARS} characters")
        for name, low, high in (
            ("confidence_score", 0, 1),
            ("priority_score", 0, 10),
            ("validator_agreement", 0, 1),
            ("akshar_cer", 0, 10),
            ("required_reviews", 1, 7),
        ):
            value = getattr(self, name)
            if value is not None and not low <= value <= high:
                problems.append(f"{name}={value} is outside {low}..{high}")
        if not self.generation_method:
            problems.append("generation_method is empty")
        if self.verification_status in ("HUMAN_VERIFIED", "MULTIPLE_VALID_TARGETS") and self.human_review_count < 2:
            problems.append("a human status needs at least two independent reviews")
        return problems

    def to_dict(self) -> Dict[str, Any]:
        out: Dict[str, Any] = {}
        for f in dataclasses.fields(self):
            value = getattr(self, f.name)
            if f.name in ("alternative_roman_variants", "language_spans"):
                value = [item.to_dict() for item in value]
            out[f.name] = value
            if f.name == "roman_text":
                out["roman_normalized"] = self.roman_normalized
                out["roman_sha256"] = self.roman_sha256
            elif f.name == "unicode_text":
                out["unicode_normalized"] = self.unicode_normalized
                out["unicode_sha256"] = self.unicode_sha256
        return out

    def to_json(self) -> str:
        return json.dumps(self.to_dict(), ensure_ascii=False, separators=(",", ":"))

    @classmethod
    def from_dict(cls, data: Dict[str, Any]) -> "SentenceRecord":
        known = {f.name for f in dataclasses.fields(cls)}
        data = dict(data)
        if "id" in data:
            data.setdefault("sentence_id", data["id"])
        try:
            return cls(**{k: v for k, v in data.items() if k in known})
        except TypeError as error:
            raise SchemaError(str(error)) from error


def write_text_atomic(path: Path, chunks: Iterable[str]) -> str:
    """Writes through a temporary file and a rename; returns the SHA-256 of the content."""
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(f".{path.name}.{os.getpid()}.tmp")
    digest = hashlib.sha256()
    try:
        with tmp.open("wb") as handle:
            for chunk in chunks:
                data = chunk.encode("utf-8")
                digest.update(data)
                handle.write(data)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp, path)
    finally:
        tmp.unlink(missing_ok=True)
    return digest.hexdigest()
