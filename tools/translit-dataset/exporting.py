#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Splits, exports, the pilot report and the import into the website's review queue."""

from __future__ import annotations

import collections
import hashlib
import json
import os
import shutil
import subprocess
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Dict, Iterator, List, Optional, Sequence, Tuple

from exclusions import ExclusionIndex
from lexicon import Lexicon, VocabularyTracker
from providers import ProviderError, _host_kind, _NoRedirect
from schema import (
    CATEGORIES,
    EXPORT_BUCKETS,
    HUMAN_STATUSES,
    PIPELINE_VERSION,
    SCHEMA_VERSION,
    SPLITS,
    USABLE_STATUSES,
    RomanVariant,
    SentenceRecord,
    normalize_roman,
    sha256_text,
    stable_hash64,
    utc_now_iso,
    write_text_atomic,
)
from store import Store
from validator import DOUBT_FLAGS, RepetitionAudit

FORMATS = ("jsonl", "tsv", "hf_metadata", "manifest")
_USABLE_SQL = "status IN ({})".format(",".join(f"'{s}'" for s in USABLE_STATUSES))


class PipelineError(RuntimeError):
    """Something the caller has to decide or repair. The message says what."""


# --- Splits ------------------------------------------------------------------------------------


def assign_splits(store: Store, *, validation_pct: float, evaluation_pct: float, salt: str = "akshar-translit-split-v1") -> Dict[str, Any]:
    """Gives every new group its split, for ever.

    Groups that share a sentence pattern go together as well: a model that has seen the pattern in
    training would otherwise look better on the validation part than it is. When two patterns are
    already fixed in different splits, a new group that uses both stays unassigned.
    """
    if not (validation_pct >= 0 and evaluation_pct >= 0 and validation_pct + evaluation_pct < 100):
        raise PipelineError("validation and evaluation percentages must be positive and leave room for train")
    db = store.db
    parent: Dict[str, str] = {}

    def find(x: str) -> str:
        parent.setdefault(x, x)
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    def join(a: str, b: str) -> None:
        a, b = sorted((find(a), find(b)))
        parent[b] = a

    fixed = dict(db.execute("SELECT group_id, split FROM group_splits"))
    template_split: Dict[str, set] = collections.defaultdict(set)
    sizes: collections.Counter = collections.Counter()
    fresh: List[Tuple[str, str]] = []
    for group, template, rows in db.execute(f"SELECT group_id, template, COUNT(*) FROM records WHERE {_USABLE_SQL} GROUP BY 1, 2 ORDER BY 1, 2"):
        sizes[group] += rows
        if group in fixed:
            template_split[template].add(fixed[group])
        else:
            fresh.append((group, template))
    fresh_groups = sorted({g for g, _ in fresh})
    for group, template in fresh:
        find("g:" + group)
        if template:
            join("g:" + group, "t:" + template)
    known: Dict[str, set] = collections.defaultdict(set)
    weight: collections.Counter = collections.Counter()
    for group, template in fresh:
        if template:
            known[find("g:" + group)] |= template_split.get(template, set())
    for group in fresh_groups:
        weight[find("g:" + group)] += sizes[group]
    everything = sum(sizes.values())
    # A held-out part of one pattern repeated many times measures that pattern only.
    largest = max(5, everything * 0.01)
    assigned: collections.Counter = collections.Counter()
    conflicts = 0
    with store.transaction():
        for group in fresh_groups:
            unit = find("g:" + group)
            splits = known[unit]
            if len(splits) > 1:
                conflicts += sizes[group]
                continue
            if splits:
                split = next(iter(splits))
            elif weight[unit] > largest:
                split = "train"
            else:
                roll = stable_hash64(f"{salt}:{unit}") % 10_000 / 100
                split = "evaluation" if roll < evaluation_pct else "validation" if roll < evaluation_pct + validation_pct else "train"
            db.execute("INSERT INTO group_splits VALUES (?, ?, ?)", (group, split, utc_now_iso()))
            assigned[split] += sizes[group]
        db.execute(f"UPDATE records SET split = 'unassigned' WHERE split != 'unassigned' AND NOT ({_USABLE_SQL})")
        db.execute(f"""UPDATE records SET split = (SELECT split FROM group_splits g WHERE g.group_id = records.group_id)
            WHERE split = 'unassigned' AND {_USABLE_SQL} AND group_id IN (SELECT group_id FROM group_splits)""")
    leaks = split_leaks(store)
    if any(leaks.values()):
        raise PipelineError(f"the splits leak: {leaks}")
    return {"newly_assigned_rows": dict(sorted(assigned.items())), "unassigned_pattern_conflict": conflicts, "rows_by_split": store.by("split"), "leaks": leaks}


def split_leaks(store: Store) -> Dict[str, int]:
    """Groups, texts and sentence patterns that are in more than one split. All have to be 0."""
    one = lambda sql: store.db.execute(sql).fetchone()[0]  # noqa: E731
    crossing = "SELECT COUNT(*) FROM (SELECT 1 FROM {} WHERE r.split != 'unassigned' {} GROUP BY {} HAVING COUNT(DISTINCT r.split) > 1)"
    return {
        "groups": one(crossing.format("records r", "", "r.group_id")),
        "texts": one(crossing.format("text_keys k JOIN records r ON r.seq = k.seq", "", "k.key")),
        "patterns": one(crossing.format("records r", "AND r.template != ''", "r.template")),
    }


# --- Export ------------------------------------------------------------------------------------


def _exportable(record: SentenceRecord) -> Optional[str]:
    """Why a synthetic row stays at home, or ``None``."""
    if record.moderation_flagged:
        return "moderation_flagged"
    if record.dataset_split == "unassigned":
        return "no_split"
    if set(record.quality_flags) & DOUBT_FLAGS:
        return "doubtful_until_reviewed"
    return None


def _bucket(record: SentenceRecord) -> str:
    """The same order of questions as ``classify`` in website/api/internal/translit/export.go."""
    if record.dataset_split in ("evaluation", "validation"):
        return record.dataset_split
    if record.verification_status in ("SYNTHETIC_VALIDATED", "SYNTHETIC_HIGH_CONFIDENCE"):
        return "synthetic_validated"
    return "synthetic_train"


def _reviewed_rows(path: Path) -> Iterator[SentenceRecord]:
    """Rows people have judged, from an export of the website (``jsonl``)."""
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        row = json.loads(line)
        human = row.get("humanVerified") is True or row.get("humanCorrected") is True
        if not human or row.get("verificationStatus") not in HUMAN_STATUSES:
            continue  # an all_separated export holds synthetic rows as well
        try:
            record = SentenceRecord(
                roman_text=row["romanText"], unicode_text=row["unicodeText"], category=row["category"], sentence_id=row["id"],
                sentence_group_id=row["sentenceGroupId"], register=row.get("register") or "conversational",
                generation_method=row.get("generationMethod") or "website", generation_model=row.get("generationModel") or "",
                alternative_unicode_targets=row.get("alternativeUnicodeTargets") or [],
                alternative_roman_variants=[
                    RomanVariant(v["roman"], v.get("variantType") or "", v.get("isIntentionalTypo", False), v.get("source") or "")
                    for v in row.get("alternativeRomanVariants") or []
                ],
                corrected_grammar_text=row.get("corrected_grammar_text") or row.get("correctedGrammarText"),
                language_spans=row.get("languageSpans") or [], difficulty=row.get("difficulty") or "medium",
                has_code_mix=bool(row.get("hasCodeMix")), has_intentional_typo=bool(row.get("hasIntentionalTypo")),
                is_ambiguous=bool(row.get("isAmbiguous")), validation_method=row.get("validationMethod") or "",
                validation_model=row.get("validationModel") or "", license=row.get("license") or "CC0-1.0", dataset_split=row.get("split") or "unassigned",
            )
        except (KeyError, TypeError, ValueError) as error:
            raise PipelineError(f"{path.name}:{number}: {error}") from error
        record.verification_status = row["verificationStatus"]
        record.provenance = {"origin": "website_review", "human_corrected": row.get("humanCorrected") is True}
        yield record


_TSV = str.maketrans("\t\n\r", "   ")
_TSV_COLUMNS = (
    "id", "sentence_group_id", "split", "bucket", "roman_text", "unicode_text", "alternative_unicode_targets",
    "alternative_roman_variants", "corrected_grammar_text", "category", "register", "difficulty", "has_code_mix",
    "has_intentional_typo", "is_ambiguous", "verification_status", "human_verified", "license", "dataset_version",
)


def _tsv_row(record: SentenceRecord, bucket: str, version: str) -> str:
    human = record.verification_status in HUMAN_STATUSES
    cells = (
        record.sentence_id, record.sentence_group_id, record.dataset_split, bucket, record.roman_text, record.unicode_text,
        " | ".join(record.alternative_unicode_targets), " | ".join(v.roman for v in record.alternative_roman_variants),
        record.corrected_grammar_text or "", record.category, record.register, record.difficulty, str(record.has_code_mix).lower(),
        str(record.has_intentional_typo).lower(), str(record.is_ambiguous).lower(), record.verification_status, str(human).lower(),
        record.license, version,
    )
    return "\t".join(c.translate(_TSV) for c in cells) + "\n"


def _hf_row(record: SentenceRecord, bucket: str) -> str:
    return json.dumps({
        "id": record.sentence_id, "group_id": record.sentence_group_id, "split": record.dataset_split, "bucket": bucket,
        "input": record.roman_text, "target": record.unicode_text, "alternative_targets": record.alternative_unicode_targets,
        "category": record.category, "verification_status": record.verification_status,
        "human_verified": record.verification_status in HUMAN_STATUSES, "license": record.license,
    }, ensure_ascii=False, separators=(",", ":")) + "\n"


def _dataset_card(counts: Dict[str, int], licenses: Sequence[str], version: str) -> str:
    # One licence can be named in the header; several cannot.
    header = licenses[0].lower() if len(licenses) == 1 else "other"
    configs = "".join(f"  - split: {name}\n    path: {name}.jsonl\n" for name in EXPORT_BUCKETS if counts.get(name))
    rows = "\n".join(f"| `{name}` | {counts.get(name, 0):,} |" for name in EXPORT_BUCKETS)
    return f"""---
language: [ne, en]
license: {header}
task_categories: [translation]
tags: [transliteration, romanized-nepali, devanagari, synthetic]
configs:
- config_name: default
  data_files:
{configs}---

# Akshar Roman-Nepali transliteration {version}

Romanized Nepali as typed on phones, with the same words in Devanagari. English that was meant as
English stays in Latin script.

| Part | Rows |
| --- | ---: |
{rows}

Rows in `synthetic_*` were made and checked by programs. **No person has verified them.** The
`validation` and `evaluation` parts hold synthetic rows too, unless `human_verified` is true on the
row: report results on them apart from results on human-written text.

A sentence with all its variants and near copies is in one part only.
"""


def export_dataset(
    store: Store, folder: Path, *, version: str, formats: Sequence[str] = FORMATS, reviewed: Optional[Path] = None,
    exclusions: ExclusionIndex, allow_incomplete_exclusions: bool = False,
) -> Dict[str, Any]:
    summary = exclusions.summary()
    if not summary["complete"] and not allow_incomplete_exclusions:
        raise PipelineError(
            f"the evaluation blocklist is incomplete (missing: {', '.join(summary['missing_sources'])}). "
            "Such an export may not be called leak-free; pass --allow-incomplete-exclusions for a private trial."
        )
    leaks = split_leaks(store)
    if any(leaks.values()):
        raise PipelineError(f"the splits leak: {leaks}")
    folder.mkdir(parents=True, exist_ok=True)
    if any(folder.iterdir()):
        raise PipelineError(f"{folder} is not empty; an export is never overwritten")

    excluded: collections.Counter = collections.Counter()
    fixed = dict(store.db.execute("SELECT group_id, split FROM group_splits"))
    people: List[Tuple[str, SentenceRecord]] = []
    replaced = set()
    for record in _reviewed_rows(reviewed) if reviewed else ():
        local = fixed.get(record.sentence_group_id)
        if exclusions.check([record.roman_text], [record.unicode_text, *record.alternative_unicode_targets]):
            excluded["reviewed_blocked_eval"] += 1
        elif record.dataset_split not in SPLITS or (local and local != record.dataset_split):
            excluded["reviewed_split_conflict"] += 1
        else:
            bucket = record.dataset_split if record.dataset_split != "train" else "human_corrected" if record.provenance["human_corrected"] else "human_verified"
            people.append((bucket, record))
            replaced.add((record.sentence_group_id, normalize_roman(record.roman_text)))

    def rows() -> Iterator[Tuple[str, SentenceRecord]]:
        yield from people
        for _, record in store.records(_USABLE_SQL):
            reason = _exportable(record)
            if not reason and (record.sentence_group_id, record.roman_normalized) in replaced:
                reason = "replaced_by_review"
            if not reason and exclusions.check([record.roman_text, *(v.roman for v in record.alternative_roman_variants)], [record.unicode_text, *record.alternative_unicode_targets]):
                reason = "blocked_eval"  # the blocklist may have grown since
            if reason:
                excluded[reason] += 1
                continue
            yield _bucket(record), record

    counts: collections.Counter = collections.Counter({b: 0 for b in EXPORT_BUCKETS})
    tallies = {name: collections.Counter() for name in ("split", "verification_status", "license", "category")}
    human_rows: collections.Counter = collections.Counter()
    groups: Dict[str, str] = {}
    handles: Dict[str, Any] = {}
    files: Dict[str, Any] = {}
    partial = folder / ".partial"
    partial.mkdir()

    def write(name: str, text: str) -> None:
        if name not in handles:
            handles[name] = (partial / name).open("w", encoding="utf-8", newline="")
        handles[name].write(text)

    try:
        for bucket in EXPORT_BUCKETS:
            if "jsonl" in formats:
                write(f"{bucket}.jsonl", "")
            if "tsv" in formats:
                write(f"{bucket}.tsv", "\t".join(_TSV_COLUMNS) + "\n")
        for bucket, record in rows():
            split = groups.setdefault(record.sentence_group_id, record.dataset_split)
            if split != record.dataset_split:
                raise PipelineError(f"group {record.sentence_group_id} is in {split} and in {record.dataset_split}")
            counts[bucket] += 1
            human_rows[bucket] += record.verification_status in HUMAN_STATUSES
            tallies["split"][record.dataset_split] += 1
            tallies["verification_status"][record.verification_status] += 1
            tallies["license"][record.license] += 1
            tallies["category"][record.category] += 1
            if "jsonl" in formats:
                write(f"{bucket}.jsonl", record.to_json() + "\n")
            if "tsv" in formats:
                write(f"{bucket}.tsv", _tsv_row(record, bucket, version))
            if "hf_metadata" in formats:
                write("metadata.jsonl", _hf_row(record, bucket))
        if "hf_metadata" in formats and "jsonl" in formats:
            write("README.md", _dataset_card(counts, sorted(tallies["license"]), version))
        for name, handle in handles.items():
            handle.flush()
            os.fsync(handle.fileno())
            handle.close()
        for name in sorted(handles):
            files[name] = {"sha256": _file_sha256(partial / name), "bytes": (partial / name).stat().st_size}
            os.replace(partial / name, folder / name)
    finally:
        for handle in handles.values():
            handle.close()
        shutil.rmtree(partial, ignore_errors=True)

    manifest = {
        "name": "akshar-roman-nepali-transliteration", "version": version, "schema_version": SCHEMA_VERSION, "pipeline_version": PIPELINE_VERSION,
        "created_at": utc_now_iso(), "rows": sum(counts.values()), "groups": len(groups),
        "buckets": {b: {"rows": counts[b], "human_verified_rows": human_rows[b]} for b in EXPORT_BUCKETS},
        "splits": dict(sorted(tallies["split"].items())), "statuses": dict(sorted(tallies["verification_status"].items())),
        "licenses": dict(sorted(tallies["license"].items())), "categories": dict(sorted(tallies["category"].items())),
        "excluded": dict(sorted(excluded.items())),
        "leakage": {"evaluation_blocklist": summary, "crossing_splits": leaks, "claimed_leak_free": summary["complete"]},
        "evaluation_note": "Synthetic rows of the evaluation bucket are no benchmark: the final evaluation needs text written by people, reported separately.",
        "akshar_diagnostic": {"engine_version": store.get("engine_version"), "used_as_ground_truth": False},
        "files": files,
    }
    # The manifest is written last: a folder without one is an unfinished export.
    write_text_atomic(folder / "manifest.json", [json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"])
    return manifest


def _file_sha256(path: Path) -> str:
    with path.open("rb") as handle:
        return hashlib.file_digest(handle, "sha256").hexdigest()


# --- Report ------------------------------------------------------------------------------------


def _share(part: float, whole: float) -> Optional[float]:
    return round(part / whole, 4) if whole else None


def build_report(store: Store, lexicon: Lexicon, *, reviewed: Optional[Path] = None) -> Dict[str, Any]:
    """The nine pilot measures of section 18.

    What only people can judge is ``null`` with a reason. Figures the rules can give instead are
    under ``proxies`` and must not be quoted as the measure itself.
    """
    stats = store.stats()
    statuses, flags, categories, lengths, registers = (collections.Counter() for _ in range(5))
    tags, personas, kinds, words = (collections.Counter() for _ in range(4))
    validated = aligned = mixed = mixed_ok = protected = rare_rows = typo_rows = variants = typo_variants = disagree = diagnosed = audits = 0
    confidence = similarity = cer = 0.0
    model_checked = model_agreed = 0
    repetition = RepetitionAudit()
    rows = 0
    writing_errors = {"listed_misspelling", "malformed_devanagari", "word_not_in_lexicon", "missing_final_punctuation", "full_stop_instead_of_purnabiram", "punctuation_spacing"}
    clean_language = 0
    mix_errors = {"english_converted_to_devanagari", "untransliterated_nepali", "protected_text_altered", "mixed_script_word"}
    for _, record in store.records():
        rows += 1
        statuses[record.verification_status] += 1
        if not record.validation_method:
            continue
        validated += 1
        found = set(record.quality_flags)
        flags.update(found)
        clean_language += not found & writing_errors
        confidence += record.confidence_score
        similarity += record.provenance.get("alignment_score", 0.0)
        aligned += not found & {"missing_word", "added_word", "substituted_word", "translation_or_paraphrase_drift"}
        if record.language_spans:
            mixed += 1
            mixed_ok += not found & mix_errors
            protected += any(s.lang == "und" for s in record.language_spans)
        if record.validator_agreement is not None:
            model_checked += 1
            model_agreed += record.validator_agreement == 1
        if record.akshar_engine_output is not None:
            diagnosed += 1
            disagree += record.akshar_disagrees
            cer += record.akshar_cer or 0
        if record.verification_status not in USABLE_STATUSES:
            continue
        categories[record.category] += 1
        lengths[record.length_bucket] += 1
        registers[record.register] += 1
        tags.update(record.roman_variant_tags)
        personas[record.provenance.get("roman_habit", "model")] += 1
        kinds[record.provenance.get("source_kind", record.generation_method)] += 1
        audits += record.is_audit_sample
        typo_rows += record.has_intentional_typo
        variants += len(record.alternative_roman_variants)
        typo_variants += sum(v.isIntentionalTypo for v in record.alternative_roman_variants)
        content = VocabularyTracker.content_words(record.unicode_text)
        words.update(content)
        rare_rows += any(lexicon.is_rare(w) for w in content)
        repetition.add(record)
    usable = sum(categories.values())
    offered = sum(v for k, v in stats.items() if k.startswith("offered_"))
    exact = stats.get("duplicate_exact", 0) + stats.get("duplicate_unicode", 0)
    group_sizes = [n for (n,) in store.db.execute(f"SELECT COUNT(*) FROM records WHERE {_USABLE_SQL} GROUP BY group_id")]
    top_word, top_count = words.most_common(1)[0] if words else ("", 0)
    repeated = repetition.summary()

    agreement: Dict[str, Any] = {"value": None, "why_null": "no human reviews were supplied; pass --reviewed <export of the website>"}
    if reviewed:
        judged = list(_reviewed_rows(reviewed))
        unchanged = [r for r in judged if not r.provenance["human_corrected"]]
        agreement = {"value": _share(len(unchanged), len(judged)), "reviewed_rows": len(judged), "corrected_rows": len(judged) - len(unchanged),
                     "meaning": "share of finally approved rows that people left unchanged"}
    needs_people = "needs native speakers; no program in this pipeline can measure it"

    metrics = {
        "1_linguistic_accuracy": {
            "value": None, "why_null": needs_people,
            "proxies": {
                "rows_without_spelling_or_punctuation_flag": _share(clean_language, validated),
                "mean_rule_confidence": _share(confidence, validated),
                "independent_model_agreement": _share(model_agreed, model_checked),
                "independently_checked_rows": model_checked,
            },
        },
        "2_romanization_naturalness": {
            "value": None, "why_null": needs_people,
            "proxies": {
                "typing_habits": dict(personas.most_common()), "spelling_tags": dict(tags.most_common(20)),
                "variants_per_row": _share(variants, usable), "labelled_typo_rows": _share(typo_rows, usable),
                "labelled_typo_variants": _share(typo_variants, variants),
            },
        },
        "3_semantic_and_phonetic_alignment": {
            "value": _share(aligned, validated), "meaning": "rows whose words match one to one by sound; meaning itself is not judged",
            "mean_sound_similarity": _share(similarity, validated),
            "rejected_as_drift": flags["translation_or_paraphrase_drift"],
        },
        "4_english_preservation": {"value": _share(mixed_ok, mixed), "rows_with_latin_text": mixed, "rows_with_url_mail_or_handle": protected},
        "5_vocabulary_diversity": {
            "value": len(words), "meaning": "distinct content words (stems)", "running_content_words": sum(words.values()),
            "seen_once": sum(n == 1 for n in words.values()), "rows_with_rare_word": _share(rare_rows, usable),
            "most_used_word": top_word, "most_used_word_share_pct": round(100 * top_count / usable, 3) if usable else None,
            "categories_covered": sum(categories[c] > 0 for c in CATEGORIES),
        },
        "6_duplication_rate": {
            "value": _share(exact + stats.get("duplicate_near", 0), offered), "meaning": "share of offered pairs refused as copies",
            "exact": exact, "near": stats.get("duplicate_near", 0),
            "rows_in_groups_of_two_or_more": _share(sum(n for n in group_sizes if n > 1), usable), "largest_group": max(group_sizes, default=0),
            "distinct_patterns": repeated["distinct_templates"], "largest_pattern_share": repeated["largest_template_share"], "repeated_phrases": repeated["repeated_phrases"][:10],
        },
        "7_generation_cost": {
            "value": 0 if not stats.get("paid_endpoint_requests") else None, "currency": "USD",
            "why_null": "a non-local endpoint was used; read the price from the provider" if stats.get("paid_endpoint_requests") else None,
            "prompt_tokens": stats.get("prompt_tokens", 0), "completion_tokens": stats.get("completion_tokens", 0), "model_requests": stats.get("requests", 0),
            "note": "Tokens spent by coding agents on shards are not visible here.",
        },
        "8_processing_speed": {
            "value": _share(rows, stats.get("generate_seconds", 0) + stats.get("validate_seconds", 0)), "unit": "pairs per second, generated and validated",
            "generated_per_second": _share(stats.get("accepted", 0), stats.get("generate_seconds", 0)),
            "validated_per_second": _share(stats.get("validated_rows", 0), stats.get("validate_seconds", 0)),
        },
        "9_human_verification_agreement": agreement,
    }
    return {
        "created_at": utc_now_iso(), "pipeline_version": PIPELINE_VERSION, "phase": store.get("phase"), "target": store.get("target"),
        "rows": rows, "validated": validated, "usable": usable, "target_reached": usable >= (store.get("target") or 0),
        "exhausted_categories": store.get("exhausted", []), "statuses": dict(sorted(statuses.items())), "metrics": metrics,
        "distribution": {"category": dict(sorted(categories.items())), "length": dict(sorted(lengths.items())), "register": dict(sorted(registers.items())), "source": dict(kinds.most_common()), "split": store.by("split")},
        "quality_flags": dict(flags.most_common()), "audit_samples": audits,
        "akshar_diagnostic": {
            "rows": diagnosed, "disagreement": _share(disagree, diagnosed), "mean_character_error_rate": _share(cer, diagnosed), "engine_version": store.get("engine_version"),
            "note": "How often the engine differs from this synthetic data. Not an accuracy of either side.",
        },
        "evaluation_blocklist": store.get("exclusions"), "blocked_by_blocklist": sum(int(v) for k, v in stats.items() if k.startswith("blocked_eval")),
        "counters": stats, "failures_logged": store.db.execute("SELECT COUNT(*) FROM failures").fetchone()[0],
    }


def report_markdown(report: Dict[str, Any]) -> str:
    def show(value: Any) -> str:
        if value is None:
            return "not measured"
        return f"{value:,}" if isinstance(value, (int, float)) else str(value)

    lines = [
        f"# Transliteration dataset report ({report['phase']})", "",
        f"{report['usable']:,} usable pairs of a target of {report['target'] or 0:,}. {'Target reached.' if report['target_reached'] else 'Target not reached.'} Created {report['created_at']}.", "",
        "No row has been verified by a person unless measure 9 has a value. Proxies are not the measure.", "",
        "| Measure | Value | Notes |", "| --- | ---: | --- |",
    ]
    for name, metric in report["metrics"].items():
        notes = []
        if metric.get("why_null"):
            notes.append(metric["why_null"])
        if metric.get("meaning") or metric.get("unit"):
            notes.append(metric.get("meaning") or metric["unit"])
        notes += [f"{k.replace('_', ' ')} {show(v)}" for k, v in {**metric, **metric.get("proxies", {})}.items() if isinstance(v, (int, float)) and k != "value" and not isinstance(v, bool)]
        lines.append(f"| {name.replace('_', ' ', 1).replace('_', ' ')} | {show(metric['value'])} | {'; '.join(notes)} |")
    for title, table in (("Status", report["statuses"]), ("Category", report["distribution"]["category"]), ("Split", report["distribution"]["split"]), ("Flag", report["quality_flags"])):
        lines += ["", f"| {title} | Rows |", "| --- | ---: |", *(f"| `{k}` | {v:,} |" for k, v in table.items())]
    blocklist = report["evaluation_blocklist"] or {}
    lines += ["", f"Evaluation blocklist complete: {'yes' if blocklist.get('complete') else 'NO'}. Candidates it refused: {report['blocked_by_blocklist']:,}."]
    if report["exhausted_categories"]:
        lines += ["", "Without fresh sentences under the caps: " + ", ".join(report["exhausted_categories"]) + "."]
    return "\n".join(lines) + "\n"


# --- Import into the website -------------------------------------------------------------------

_BODY_LIMIT = 3_900_000  # the endpoint takes 4 MiB


def import_item(record: SentenceRecord) -> Dict[str, Any]:
    """One item of ``POST /api/v1/admin/translit/batches``. The server moderates and samples again."""
    return {
        "sentenceGroupId": record.sentence_group_id, "romanText": record.roman_text, "unicodeText": record.unicode_text,
        "alternativeUnicodeTargets": record.alternative_unicode_targets, "alternativeRomanVariants": [v.to_dict() for v in record.alternative_roman_variants],
        "correctedGrammarText": record.corrected_grammar_text or "", "languageSpans": [s.to_dict() for s in record.language_spans],
        "category": record.category, "register": record.register, "lengthBucket": record.length_bucket, "difficulty": record.difficulty,
        "hasCodeMix": record.has_code_mix, "hasIntentionalTypo": record.has_intentional_typo, "isAmbiguous": record.is_ambiguous,
        "vocabularyCoverage": record.vocabulary_coverage, "romanVariantTags": record.roman_variant_tags,
        "aksharEngineOutput": record.akshar_engine_output, "aksharEngineVersion": record.akshar_engine_version,
        "aksharDisagrees": record.akshar_disagrees, "aksharCer": record.akshar_cer, "confidenceScore": record.confidence_score,
        "validatorAgreement": record.validator_agreement, "qualityFlags": record.quality_flags, "verificationStatus": record.verification_status,
        "priorityScore": record.priority_score, "isAuditSample": record.is_audit_sample,
        "provenance": {**record.provenance, "pipeline_version": PIPELINE_VERSION, "pipeline_id": record.sentence_id, "offline_split": record.dataset_split},
        "license": record.license,
    }


def import_batches(store: Store, target: str, *, size: int, include_evaluation: bool, limit: int = 0) -> Iterator[Tuple[Dict[str, Any], List[SentenceRecord]]]:
    """Batches of rows not yet sent to ``target``, one kind of provenance and one phase each."""
    where = f"{_USABLE_SQL} AND split != 'unassigned' AND id NOT IN (SELECT id FROM imports WHERE target = ?)"
    if not include_evaluation:
        where += " AND split != 'evaluation'"
    open_batches: Dict[Tuple[str, ...], List[Tuple[SentenceRecord, str]]] = {}
    weights: collections.Counter = collections.Counter()

    def finish(kind: Tuple[str, ...]) -> Tuple[Dict[str, Any], List[SentenceRecord]]:
        rows = open_batches.pop(kind)
        weights.pop(kind)
        names = ("phase", "generationMethod", "generationModel", "validationMethod", "validationModel", "license")
        digest = sha256_text("\n".join(r.sentence_id for r, _ in rows))[:20]
        body = {"batchKey": f"offline-{kind[0]}-{digest}", **dict(zip(names, kind)), "items": [json.loads(text) for _, text in rows]}
        return body, [r for r, _ in rows]

    phases = dict(store.db.execute("SELECT id, phase FROM records")) if store.total() else {}
    for _, record in store.records(where, (target,), limit=limit or -1):
        if record.moderation_flagged:
            continue
        kind = (phases[record.sentence_id], record.generation_method, record.generation_model, record.validation_method, record.validation_model, record.license)
        text = json.dumps(import_item(record), ensure_ascii=False, separators=(",", ":"))
        weight = len(text.encode()) + 1
        if kind in open_batches and (len(open_batches[kind]) >= size or weights[kind] + weight > _BODY_LIMIT - 4096):
            yield finish(kind)
        open_batches.setdefault(kind, []).append((record, text))
        weights[kind] += weight
    for kind in sorted(open_batches):
        yield finish(kind)


def push_api(base_url: str, body: Dict[str, Any], cookie: str) -> Dict[str, Any]:
    parts = urllib.parse.urlsplit(base_url)
    if parts.scheme != "https" and _host_kind(base_url) != "loopback":
        raise PipelineError("the session cookie is sent over https only (or to this machine)")
    request = urllib.request.Request(
        base_url.rstrip("/") + "/api/v1/admin/translit/batches", data=json.dumps(body, ensure_ascii=False, separators=(",", ":")).encode(),
        headers={"Content-Type": "application/json", "Cookie": cookie, "User-Agent": "akshar-translit-pipeline"},
    )
    try:
        with urllib.request.build_opener(_NoRedirect).open(request, timeout=120) as response:
            return json.loads(response.read())
    except urllib.error.HTTPError as error:
        raise PipelineError(f"HTTP {error.code}: {error.read(500).decode(errors='replace')}") from error
    except (OSError, ProviderError) as error:
        raise PipelineError(f"the import endpoint did not answer: {error}") from error


# The same rows, first revisions and events as AdminIngest writes. PostgreSQL has no moderation and
# no evaluation keys of its own here, so this way in is for a database under your own control.
_IMPORT_SQL = r"""
\set ON_ERROR_STOP on
SET client_encoding = 'UTF8';
BEGIN;
SELECT pg_advisory_xact_lock(hashtext('akshar-translit-ingest')) \g /dev/null
CREATE TEMP TABLE incoming (line BIGSERIAL, doc JSONB NOT NULL) ON COMMIT DROP;
COPY incoming (doc) FROM STDIN WITH (FORMAT csv, QUOTE E'\x01', DELIMITER E'\x02');
%(rows)s
\.
WITH head AS (SELECT doc FROM incoming WHERE line = 1),
batch AS (
    INSERT INTO translit_dataset_batches AS b (batch_key, phase, generation_method, generation_model, validation_method, validation_model, license)
    SELECT doc->>'batchKey', doc->>'phase', doc->>'generationMethod', doc->>'generationModel', doc->>'validationMethod', doc->>'validationModel', doc->>'license' FROM head
    ON CONFLICT (batch_key) DO UPDATE SET metrics = b.metrics RETURNING id, batch_key),
item AS (SELECT line, doc FROM incoming WHERE line > 1),
ins AS (
    INSERT INTO translit_sentences (batch_id, sentence_group_id, roman_text, roman_normalized, roman_sha256, unicode_text, unicode_normalized, unicode_sha256,
        original_roman_text, original_unicode_text, alternative_unicode_targets, alternative_roman_variants, corrected_grammar_text, language_spans, category, register,
        length_bucket, difficulty, has_code_mix, has_intentional_typo, is_ambiguous, vocabulary_coverage, roman_variant_tags, generation_method, generation_model,
        validation_method, validation_model, akshar_engine_output, akshar_engine_version, akshar_disagrees, akshar_cer, confidence_score, validator_agreement,
        quality_flags, verification_status, priority_score, is_audit_sample, required_reviews, provenance, license)
    SELECT batch.id, COALESCE((SELECT s.sentence_group_id FROM translit_sentences s WHERE s.unicode_sha256 = item.doc->>'unicodeSha256' ORDER BY s.created_at, s.id LIMIT 1), (item.doc->>'sentenceGroupId')::uuid),
        item.doc->>'romanText', item.doc->>'romanNormalized', item.doc->>'romanSha256', item.doc->>'unicodeText', item.doc->>'unicodeText', item.doc->>'unicodeSha256',
        item.doc->>'romanText', item.doc->>'unicodeText', item.doc->'alternativeUnicodeTargets', item.doc->'alternativeRomanVariants', NULLIF(item.doc->>'correctedGrammarText', ''),
        item.doc->'languageSpans', item.doc->>'category', item.doc->>'register', item.doc->>'lengthBucket', item.doc->>'difficulty', (item.doc->>'hasCodeMix')::boolean,
        (item.doc->>'hasIntentionalTypo')::boolean, (item.doc->>'isAmbiguous')::boolean, item.doc->'vocabularyCoverage', item.doc->'romanVariantTags',
        head.doc->>'generationMethod', head.doc->>'generationModel', head.doc->>'validationMethod', head.doc->>'validationModel',
        item.doc->>'aksharEngineOutput', item.doc->>'aksharEngineVersion', (item.doc->>'aksharDisagrees')::boolean, (item.doc->>'aksharCer')::real,
        (item.doc->>'confidenceScore')::real, (item.doc->>'validatorAgreement')::real, item.doc->'qualityFlags', item.doc->>'verificationStatus',
        (item.doc->>'priorityScore')::real, (item.doc->>'isAuditSample')::boolean, (item.doc->>'requiredReviews')::smallint, item.doc->'provenance', item.doc->>'license'
    FROM item CROSS JOIN batch CROSS JOIN head ORDER BY line
    ON CONFLICT (roman_sha256, unicode_sha256) DO NOTHING
    RETURNING id, unicode_text, alternative_unicode_targets, corrected_grammar_text, verification_status),
revision AS (
    INSERT INTO translit_revisions (sentence_id, revision_no, source, unicode_text, alternative_unicode_targets, corrected_grammar_text, notes)
    SELECT id, 1, 'generator', unicode_text, alternative_unicode_targets, corrected_grammar_text, 'Initial batch revision' FROM ins),
event AS (
    INSERT INTO translit_lifecycle_events (sentence_id, to_status, actor_kind, reason, detail)
    SELECT ins.id, verification_status, 'system', 'batch ingest', jsonb_build_object('batchKey', batch_key) FROM ins CROSS JOIN batch)
SELECT 'inserted=' || (SELECT COUNT(*) FROM ins) || ' duplicates=' || (SELECT COUNT(*) FROM item) - (SELECT COUNT(*) FROM ins);
UPDATE translit_dataset_batches b SET
    row_count = (SELECT COUNT(*) FROM translit_sentences s WHERE s.batch_id = b.id),
    duplicate_count = (SELECT COUNT(*) FROM incoming) - 1 - (SELECT COUNT(*) FROM translit_sentences s WHERE s.batch_id = b.id)
WHERE batch_key = (SELECT doc->>'batchKey' FROM incoming WHERE line = 1);
COMMIT;
"""


def postgres_environment(dsn: str) -> Dict[str, str]:
    """``DATABASE_URL`` as the variables ``psql`` reads. On its command line others could see the password."""
    parts = urllib.parse.urlsplit(dsn)
    if parts.scheme not in ("postgres", "postgresql") or not parts.path.strip("/"):
        raise PipelineError("DATABASE_URL has to look like postgresql://user:password@host:port/database")
    options = dict(urllib.parse.parse_qsl(parts.query))
    names = {"sslmode": "PGSSLMODE", "sslrootcert": "PGSSLROOTCERT", "host": "PGHOST", "application_name": "PGAPPNAME", "connect_timeout": "PGCONNECT_TIMEOUT"}
    found = {
        "PGHOST": parts.hostname, "PGPORT": str(parts.port or ""), "PGUSER": urllib.parse.unquote(parts.username or ""),
        "PGPASSWORD": urllib.parse.unquote(parts.password or ""), "PGDATABASE": urllib.parse.unquote(parts.path.strip("/")),
        **{names[k]: v for k, v in options.items() if k in names},
    }
    return {k: v for k, v in found.items() if v}


def push_postgres(body: Dict[str, Any], records: Sequence[SentenceRecord], dsn: str) -> Dict[str, Any]:
    connection = postgres_environment(dsn)
    if not shutil.which("psql"):
        raise PipelineError("psql is not installed; use --api-url, or run this where psql is")
    allowed = {"SYNTHETIC_VALIDATED", "SYNTHETIC_HIGH_CONFIDENCE", "PENDING_HUMAN_VERIFICATION"}
    if any(r.verification_status not in allowed for r in records):
        raise PipelineError("only automated statuses may be imported")
    lines = [{k: v for k, v in body.items() if k != "items"}]
    for item, record in zip(body["items"], records):
        lines.append({**item, "romanNormalized": record.roman_normalized, "romanSha256": record.roman_sha256, "unicodeSha256": record.unicode_sha256, "requiredReviews": record.required_reviews})
    rows = "\n".join(json.dumps(line, ensure_ascii=False, separators=(",", ":")) for line in lines)
    done = subprocess.run(
        ["psql", "-X", "-q", "-A", "-t"], input=_IMPORT_SQL.replace("%(rows)s", rows), capture_output=True, text=True, encoding="utf-8",
        env={**os.environ, **connection}, timeout=600,
    )
    if done.returncode:
        raise PipelineError("psql: " + done.stderr.strip()[-800:])
    answer = next((line for line in done.stdout.splitlines() if line.startswith("inserted=")), "")
    return {k: int(v) for k, v in (part.split("=") for part in answer.split())}
